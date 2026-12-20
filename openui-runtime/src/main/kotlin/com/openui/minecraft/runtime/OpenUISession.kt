package com.openui.minecraft.runtime

import com.openui.lang.ActionStep
import com.openui.lang.EvaluationContext
import com.openui.lang.MutationResult
import com.openui.lang.OpenUIActionPlanValue
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSource
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.ParseResult
import com.openui.lang.RefType
import com.openui.lang.Store
import com.openui.lang.mergeStatements
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Runs one rendered OpenUI program. Call it and its host callbacks on one owner thread.
 * A network reader can enqueue chunks onto that thread. [tick] applies async tool completions
 * there and advances refresh timers. Callbacks may read the current frame.
 */
public class OpenUISession(
    public val library: RuntimeLibrary = RuntimeLibrary.default(),
    private val tools: ToolProvider? = null,
    private val persistedState: OpenUIObject = OpenUIObject.Empty,
    private val onFrame: (RenderFrame) -> Unit = {},
    private val onAction: (ActionEvent) -> Unit = {},
    private val onErrors: (List<OpenUIError>) -> Unit = {},
    /** Marks buttons that cancel a form, so they skip validation. Defaults to [isBundledCancel]. */
    private val isCancel: (RenderNode) -> Boolean = ::isBundledCancel,
) : AutoCloseable {
    private enum class StreamState { Ready, Streaming, Failed }

    private val frameListeners = LinkedHashSet<(RenderFrame) -> Unit>()
    private var store = Store().apply { initialize(OpenUIObject.Empty, persistedState) }
    private var text = StringBuilder()
    private var parser = library.parser.stream()
    private var message = MessageContent()
    private var parsed: ParseResult? = null
    private var streamState = StreamState.Ready
    private val streaming: Boolean get() = streamState == StreamState.Streaming
    private val actionsEnabled: Boolean get() = streamState == StreamState.Ready
    private var parseFailure: OpenUIError? = null
    private var emittedErrors = emptyList<OpenUIError>()
    private val nodes = NodeTree(library.formNameProps)
    private var tree = nodes.build(null)
    private val forms = Forms(store)
    private val actions = Actions(this, onAction)
    private val work = ConcurrentLinkedQueue<() -> Unit>()
    private val queries = QueryManager(::requestTool, ::toolNames)
    private class MutationEntry(val toolName: String, var pending: ((Boolean) -> Unit)?) {
        var result = MutationResult(MutationResult.Status.Loading)
        var error: OpenUIError? = null
    }

    private val mutations = LinkedHashMap<String, MutationEntry>()
    private val actionErrors = LinkedHashMap<String, List<OpenUIError>>()
    @Volatile private var closed = false

    /** Current source, including an unfinished tail when streaming. */
    public val source: String get() = text.toString()

    /** Current snapshot, updated synchronously after each owner-thread operation. */
    public var frame: RenderFrame = RenderFrame(
        null, store.snapshot, OpenUIObject.Empty, false, true, true, emptyList(), emptyList(), emptyList(),
        emptyMap(), emptyMap(), emptyMap(), emptyMap(),
    )
        private set

    /** Listens for subsequent frames on the owner thread. Read [frame] for the current snapshot. */
    public fun subscribe(listener: (RenderFrame) -> Unit): AutoCloseable {
        ensureOpen()
        // A distinct registration allows the same callback to subscribe more than once.
        val registration: (RenderFrame) -> Unit = { listener(it) }
        frameListeners += registration
        return AutoCloseable { frameListeners.remove(registration) }
    }

    /** Appends a chunk, starting a fresh program if the previous stream ended or failed. */
    public fun push(chunk: String): RenderFrame {
        ensureOpen()
        if (!streaming) {
            newProgram()
            streamState = StreamState.Streaming
        }
        val start = text.length
        text.append(chunk)
        val marked = message.push(text, chunk, start)
        readParse { if (marked == null) parser.push(chunk) else parser.set(marked) }
        return refresh()
    }

    /** Finalizes a stream and enables its tool declarations. */
    public fun end(): RenderFrame {
        ensureOpen()
        if (!streaming) return frame
        streamState = StreamState.Ready
        // Batch canonicalization avoids the vendored streamer's malformed-input split divergence.
        readParse(finalizing = true) { library.parser.parse(MessageContent.extract(source)) }
        return refresh()
    }

    /** Stops an interrupted stream at its preview and keeps its actions and tools disabled. */
    public fun failStream(): RenderFrame {
        ensureOpen()
        if (streamState == StreamState.Failed) return frame
        streamState = StreamState.Failed
        invalidateMutations()
        return refresh()
    }

    /** Replaces the program with a complete batch response. */
    public fun load(source: String): RenderFrame {
        ensureOpen()
        newProgram()
        text.append(source)
        readParse { library.parser.parse(MessageContent.extract(source)) }
        return refresh()
    }

    /** Applies a completed §7 reply while keeping the state store and retained node identities. */
    public fun applyPatch(patch: String): RenderFrame {
        ensureOpen()
        check(actionsEnabled) { "Complete the current stream before applying a patch" }
        text = StringBuilder(mergeStatements(MessageContent.extract(source), MessageContent.extract(patch)))
        readParse { library.parser.parse(MessageContent.extract(source)) }
        reconcileMutations()
        return refresh()
    }

    /** Writes a user-controlled variable and re-evaluates dependent content. */
    public fun setState(name: String, value: OpenUIValue): RenderFrame {
        ensureOpen()
        require(name.startsWith("$")) { "State variables must start with $" }
        return if (store.set(name, value)) refresh() else frame
    }

    internal fun runSet(step: ActionStep.SetState) {
        val value = trackActionErrors("set:${step.target}") { evaluation ->
            parsed?.evaluate(step.valueAst, evaluation).orNullValue()
        }
        store.set(step.target, value)
        refresh()
    }

    internal fun formPayload(origin: RenderNode): OpenUIObject = forms.payload(origin, tree.byIdentity)

    internal fun resetState(names: List<String>) {
        val defaults = parsed?.stateDeclarations
        var changed = false
        for (name in names) {
            if (store.set(name, defaults?.get(name).orNullValue(), pristine = true)) changed = true
        }
        if (changed) refresh()
    }

    /** Resolves a deferred Set step against the current state. */
    public fun evaluateSetValue(step: ActionStep.SetState): OpenUIValue =
        parsed?.evaluate(step.valueAst, context()).orNullValue()

    private fun fieldReady(node: RenderNode): Boolean =
        actionsEnabled || parsed?.isOpenComponent(node.element.componentId) == false

    /** Registers a visible field so untouched values participate in form validation. */
    public fun mountField(identity: NodeIdentity, spec: FieldSpec): Boolean {
        ensureOpen()
        val node = frame.node(identity) ?: return false
        if (!fieldReady(node) || forms.field(node, spec) == null) return false
        forms.mount(identity, spec)
        return true
    }

    /** Reads the current value for a visible field, including a two-way binding. */
    public fun fieldValue(identity: NodeIdentity, spec: FieldSpec): OpenUIValue? =
        frame.node(identity)?.let { forms.field(it, spec) }?.let(forms::value)

    /** Applies a native field edit and validates its current value. */
    public fun editField(identity: NodeIdentity, spec: FieldSpec, value: OpenUIValue): Boolean {
        ensureOpen()
        val node = frame.node(identity) ?: return false
        if (!fieldReady(node)) return false
        val field = forms.field(node, spec) ?: return false
        forms.mount(identity, spec)
        forms.check(identity)
        val binding = field.binding
        if (binding == null) {
            forms.write(field, value)
        } else {
            val current = parsed ?: return false
            val assigned = trackActionErrors("binding:${binding.target}") { evaluation ->
                current.setValue(binding, value, evaluation)
            }
            store.set(binding.target, assigned)
        }
        refresh()
        return true
    }

    /**
     * Dispatches the visible component's action prop. A missing plan sends [label] as a
     * conversation event. Buttons follow the form validation rules for their action.
     */
    public fun press(
        identity: NodeIdentity,
        label: String,
        actionProp: String = "action",
        validate: Boolean = shouldValidatePress(identity, actionProp),
    ): CompletionStage<Boolean> {
        ensureOpen()
        if (!actionsEnabled) return CompletableFuture.completedFuture(false)
        val node = frame.node(identity) ?: return CompletableFuture.completedFuture(false)
        if (validate && !forms.validate(node.formIdentity, tree.byIdentity)) {
            refresh()
            return CompletableFuture.completedFuture(false)
        }
        val action = node.element.props[actionProp]
        val steps = when {
            action is OpenUIActionPlanValue -> action.steps
            action == null || action.isNull -> listOf(ActionStep.ContinueConversation(label, null))
            else -> return CompletableFuture.completedFuture(false)
        }
        return actions.run(steps, node)
    }

    private fun shouldValidatePress(identity: NodeIdentity, actionProp: String): Boolean {
        if (identity.componentType != "Button") return true
        val node = frame.node(identity) ?: return true
        val plan = node.element.props[actionProp] as? OpenUIActionPlanValue ?: return true
        if (isCancel(node)) return false
        return plan.steps.any { step ->
            step is ActionStep.ContinueConversation || step is ActionStep.Custom ||
                (step is ActionStep.Run && step.refType == RefType.Mutation)
        }
    }

    /** Requests a fresh fetch for a query, including one in the error state. */
    public fun retryQuery(statementId: String): Boolean {
        ensureOpen()
        val result = parsed ?: return false
        if (!actionsEnabled) return false
        val started = queries.update(result, context(), true, System.nanoTime(), statementId)
        if (started) refresh()
        return started
    }

    /** Drains asynchronous completions and starts any refreshes whose interval has elapsed. */
    public fun tick(): RenderFrame {
        ensureOpen()
        // Snapshot the queue boundary so an immediate tool cannot feed an unbounded tick.
        var remaining = work.size
        while (remaining-- > 0) {
            val job = work.poll() ?: break
            job()
            refresh()
        }
        if (tools != null && actionsEnabled && queries.hasDue(System.nanoTime())) refresh()
        return frame
    }

    /** Serializes the evaluated tree, with optional variable declarations. */
    public fun serializeTree(stateDeclarations: OpenUIObject = OpenUIObject.Empty): String =
        frame.root?.let { TreeSerializer(library).serialize(it, stateDeclarations) }.orEmpty()

    /** Stops pending plans and discards future tool results. */
    override fun close() {
        if (closed) return
        closed = true
        frameListeners.clear()
        invalidateMutations()
        queries.clear()
        work.clear()
    }

    internal fun runMutation(id: String, completed: (Boolean) -> Unit) {
        val result = parsed
        val declaration = result?.mutationStatements?.firstOrNull { it.statementId == id }
        if (!actionsEnabled || result == null || declaration == null || mutations[id]?.result?.status == MutationResult.Status.Loading) {
            completed(false)
            return
        }
        val node = trackActionErrors("mutation:$id") { evaluation ->
            result.toMutationNode(declaration, evaluation)
        }
        val entry = MutationEntry(node.toolName, completed)
        mutations[id] = entry
        requestTool(node.toolName, node.args) { outcome ->
            if (mutations[id] !== entry) return@requestTool
            when (outcome) {
                is ToolResult.Success -> entry.result = MutationResult(MutationResult.Status.Success, outcome.value)
                is ToolResult.Failure -> {
                    entry.result = MutationResult(MutationResult.Status.Error, error = OpenUIValue.of(outcome.message))
                    entry.error = toolDiagnostic(OpenUIErrorSource.Mutation, id, node.toolName, outcome, ::toolNames)
                }
            }
            entry.pending = null
            completed(outcome is ToolResult.Success)
        }
        refresh()
    }

    private fun newProgram() {
        invalidateMutations()
        text = StringBuilder()
        parser = library.parser.stream()
        message = MessageContent()
        streamState = StreamState.Ready
        parsed = null
        parseFailure = null
        store = Store().apply { initialize(OpenUIObject.Empty, persistedState) }
        forms.replaceStore(store)
        forms.clear()
        queries.clear()
        nodes.clear()
        emitErrors(emptyList())
    }

    private fun invalidateMutations() {
        actions.stop()
        mutations.clear()
        actionErrors.clear()
    }

    private fun reconcileMutations() {
        if (mutations.isEmpty()) return
        val result = parsed
        val declarations = result?.mutationStatements.orEmpty().associateBy { it.statementId }
        val evaluation = context()
        val removed = mutations.keys.filter { id ->
            val declaration = declarations[id]
            val tool = if (result != null && declaration != null) result.toMutationNode(declaration, evaluation).toolName else null
            tool != mutations.getValue(id).toolName
        }
        val stopped = removed.mapNotNull { id ->
            actionErrors.remove("mutation:$id")
            mutations.remove(id)?.pending
        }
        stopped.forEach { it(false) }
    }

    private fun readParse(finalizing: Boolean = false, parse: () -> ParseResult) {
        parseFailure = library.setupError
        if (parseFailure != null) return
        try {
            val result = parse()
            val meta = result.meta
            if (!streaming && meta.statementCount == 0 && text.isNotBlank()) {
                parseFailure = OpenUIError(OpenUIErrorSource.Parser, OpenUIErrorCode.ParseFailed, "Response contains no statements")
            }
            if (streaming || finalizing) store.discardMissingDefaults(result.stateDeclarations)
            store.initialize(result.stateDeclarations, OpenUIObject.Empty)
            queries.bind(result.queryStatements)
            parsed = result
        } catch (failure: Exception) {
            parsed = null
            queries.clear()
            parseFailure = OpenUIError(OpenUIErrorSource.Parser, OpenUIErrorCode.ParseException, failure.message ?: "Parser failed")
        }
    }

    private fun context(reportError: (OpenUIError) -> Unit = {}): EvaluationContext =
        EvaluationContext(store.snapshot, queries.results(), mutations.mapValues { it.value.result }, reportError)

    private fun refresh(): RenderFrame {
        val result = parsed
        val runtimeErrors = mutableListOf<OpenUIError>()
        if (result != null) {
            queries.update(result, context(runtimeErrors::add), actionsEnabled, System.nanoTime())
        }
        val root = result?.evaluateRoot(context(runtimeErrors::add))
        tree = nodes.build(root)
        val meta = result?.meta
        val queryStates = queries.states()
        val errors = (
            meta?.errors.orEmpty() + listOfNotNull(parseFailure) + runtimeErrors +
                queryStates.values.mapNotNull { it.error } + mutations.values.mapNotNull { it.error } + actionErrors.values.flatten()
            ).filterNot { !actionsEnabled && it.code == OpenUIErrorCode.NoRoot }
        frame = RenderFrame(
            tree.root, store.snapshot, result?.stateDeclarations ?: OpenUIObject.Empty, streaming, actionsEnabled,
            streamState == StreamState.Failed || meta?.incomplete != false, meta?.unresolved.orEmpty(), meta?.orphaned.orEmpty(), errors,
            queryStates, forms.errors(tree.byIdentity), tree.byIdentity, tree.byStatement,
        )
        if (actionsEnabled) emitErrors(errors)
        onFrame(frame)
        frameListeners.toList().forEach { it(frame) }
        return frame
    }

    private fun <T> trackActionErrors(key: String, evaluate: (EvaluationContext) -> T): T {
        val errors = mutableListOf<OpenUIError>()
        val value = evaluate(context(errors::add))
        if (errors.isEmpty()) actionErrors.remove(key) else actionErrors[key] = errors
        return value
    }

    private fun emitErrors(errors: List<OpenUIError>) {
        if (emittedErrors == errors) return
        emittedErrors = errors
        onErrors(errors)
    }

    private fun toolNames(): Set<String> = tools?.availableNames().orEmpty()

    private fun requestTool(name: String, args: OpenUIValue, finished: (ToolResult) -> Unit) {
        try {
            val pending = tools?.call(name, args)
            if (pending == null) {
                enqueue { finished(ToolResult.Failure(OpenUIErrorCode.ToolNotFound, "Unknown tool: $name")) }
            } else {
                pending.whenComplete { value, failure ->
                    val result = when {
                        failure != null -> toolFailure(failure)
                        else -> ToolResult.Success(value.orNullValue())
                    }
                    enqueue { finished(result) }
                }
            }
        } catch (failure: Exception) {
            enqueue { finished(toolFailure(failure)) }
        }
    }

    private fun enqueue(job: () -> Unit) {
        if (!closed) work.add(job)
    }

    private fun toolFailure(failure: Throwable): ToolResult.Failure {
        val cause = if (failure is CompletionException) failure.cause ?: failure else failure
        val code = if (cause is McpToolException) OpenUIErrorCode.McpError else OpenUIErrorCode.ToolError
        return ToolResult.Failure(code, cause.message ?: cause.javaClass.simpleName)
    }

    private fun ensureOpen() = check(!closed) { "Session is closed" }
}

/**
 * The bundled form convention for cancel buttons: a button labeled `Cancel` whose action is a single
 * `@ToAssistant` message starting with the word `Cancel`. Pass another rule as `OpenUISession(isCancel = …)`
 * for translated or custom labels.
 */
public fun isBundledCancel(node: RenderNode): Boolean {
    val props = node.element.props
    val plan = props["action"] as? OpenUIActionPlanValue ?: return false
    val message = (plan.steps.singleOrNull() as? ActionStep.ContinueConversation)?.message ?: return false
    return props["label"]?.stringOrNull().equals("Cancel", ignoreCase = true) &&
        message.substringBefore(' ').equals("Cancel", ignoreCase = true)
}
