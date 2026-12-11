package com.openui.minecraft.runtime

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.get

/** Describes a tool in the prompt. The runtime resolves its implementation through [ToolProvider]. */
public data class ToolSpec(
    public val name: String,
    public val inputSchema: OpenUIObject,
    public val outputSchema: OpenUIObject,
    public val description: String? = null,
    public val annotations: OpenUIObject = OpenUIObject.Empty,
)

/** Overrides for the active LibrarySpec's system prompt. Null values use the library defaults. */
public data class PromptOptions(
    public val tools: List<String> = emptyList(),
    public val toolSpecs: List<ToolSpec> = emptyList(),
    public val toolCalls: Boolean? = null,
    public val bindings: Boolean? = null,
    public val builtinFunctions: Boolean? = null,
    public val editMode: Boolean? = null,
    public val inlineMode: Boolean? = null,
    public val preamble: String? = null,
    public val examples: List<String>? = null,
    public val toolExamples: List<String>? = null,
    public val additionalRules: List<String>? = null,
)

internal fun generatePrompt(library: OpenUIObject, options: PromptOptions): String {
    val defaults = library["promptOptions"].asObject()
    val toolCalls = options.toolCalls ?: defaults["toolCalls"]?.boolOrNull()
        ?: (options.tools.isNotEmpty() || options.toolSpecs.isNotEmpty())
    val bindings = options.bindings ?: defaults["bindings"]?.boolOrNull() ?: toolCalls
    val useBuiltins = options.builtinFunctions ?: defaults["builtinFunctions"]?.boolOrNull() ?: (toolCalls || bindings)
    val editMode = options.editMode ?: defaults["editMode"]?.boolOrNull() ?: false
    val inlineMode = options.inlineMode ?: defaults["inlineMode"]?.boolOrNull() ?: false
    val root = library["root"].text() ?: "Root"
    val catalog = promptCatalog
    return buildList {
        add(options.preamble ?: defaults["preamble"].text() ?: if (inlineMode) {
            "Respond with OpenUI Lang for UI requests and plain text for questions."
        } else {
            "Respond with valid OpenUI Lang only."
        })
        add(buildString {
            appendLine("## Syntax rules")
            appendLine("Write root = $root(...) first. Write each name = expression on its own line.")
            appendLine("Use positional arguments. Omit optional trailing arguments and use null to skip a middle argument.")
            appendLine("Use double-quoted strings, numbers, booleans, null, arrays, objects, or component calls.")
            appendLine("Use member access, array indexing, arithmetic, comparisons, logical operators, and ternary expressions.")
            append("Define each referenced name and make it reachable from root.")
        })
        add(componentSection(library, bindings))
        val customFunctions = library["functions"].asObject()
        if (useBuiltins || customFunctions.size > 0) {
            val functions = if (useBuiltins) catalog["builtinFunctions"].asObject().withEntries(customFunctions) else customFunctions
            add("## Functions\n" + signatures(functions, prefix = "@").joinToString("\n") +
                "\nInline the @Each template. Its loop variable is scoped to that expression.")
        }
        val actions = catalog["builtinActions"].asObject()
        val availableActions = actions.keys.filter { name ->
            when (name) {
                "Run" -> toolCalls
                "Set", "Reset" -> bindings
                else -> true
            }
        }
        val steps = OpenUIObject(availableActions.map { it to actions[it]!! }).withEntries(library["actions"].asObject())
        add(
            "## Actions\nUse one @action directly, or Action([@first(...), @second(...)]) for several actions. " +
                "Steps run in order. A Button with no action sends its label to the assistant.\n" +
                signatures(steps, prefix = "@").joinToString("\n")
        )
        if (bindings) {
            add("## State and forms\nDeclare \$name = default for writable state. Bind a field through its value prop. " +
                "Form fields share their nearest form's scope. Use structured rules such as {required: true, minLength: 2}.")
        }
        if (toolCalls) add(toolSection(options))
        add("## Hoisting and streaming\nWrite the root and its child references first, then define their statements. " +
            "A child appears as its definition streams in.")
        if (editMode) {
            add("## Edit mode\nOutput only new or changed statements. Keep existing names. " +
                "Use name = null to delete a statement. Remove child references from their parents.")
        }
        if (inlineMode) {
            add("## Inline mode\nFor UI requests, wrap OpenUI Lang in an openui-lang code fence. " +
                "Prose may surround the fence. For questions about the UI, respond in plain text.")
        }
        val examples = (options.examples ?: defaults.strings("examples")) +
            (options.toolExamples ?: defaults.strings("toolExamples"))
        if (examples.isNotEmpty()) add("## Examples\n\n" + examples.joinToString("\n\n"))
        val rules = options.additionalRules ?: defaults.strings("additionalRules")
        if (rules.isNotEmpty()) add("## Additional rules\n" + rules.joinToString("\n"))
    }.joinToString("\n\n")
}

private val promptCatalog: OpenUIObject get() = RuntimeLibrary.default().spec

private fun componentSection(library: OpenUIObject, bindings: Boolean): String = buildString {
    appendLine("## Components")
    val components = library["components"].asObject()
    val allSignatures = components.keys.mapNotNull { components[it]?.get("signature").text() }
    if (allSignatures.any { "ActionExpression" in it || restrictedSlot.containsMatchIn(it) }) {
        appendLine("ActionExpression accepts an action or Action([...]). Follow the listed action names in restricted slots.")
    }
    if (bindings || allSignatures.any { "\$binding<" in it }) {
        appendLine("Use a \$variable in a \$binding<type> prop to read and write state.")
    }
    val groups = library["componentGroups"].asItems()
    val grouped = mutableSetOf<String>()
    for (group in groups) {
        val name = group["name"].text() ?: continue
        appendLine()
        appendLine("### $name")
        for (component in group.asObject().strings("components")) {
            if (component in components.keys && grouped.add(component)) {
                appendLine(signatureLine(components[component]))
            }
        }
        group.asObject().strings("notes").forEach { appendLine(it) }
    }
    val remaining = components.keys.filterNot(grouped::contains)
    if (groups.isNotEmpty() && remaining.isNotEmpty()) {
        appendLine()
        appendLine("### Other")
    }
    remaining.forEach { appendLine(signatureLine(components[it])) }
}.trimEnd()

private val restrictedSlot = Regex("[:|] @[A-Z]")

private fun signatures(catalog: OpenUIObject, prefix: String): List<String> =
    catalog.keys.map { "$prefix${signatureLine(catalog[it])}" }

private fun signatureLine(value: OpenUIValue?): String {
    val signature = value?.get("signature").text().orEmpty()
    val description = value?.get("description").text().orEmpty()
    return if (description.isEmpty()) signature else "$signature — $description"
}

private fun OpenUIObject.strings(key: String): List<String> = get(key).asItems().mapNotNull { it.text() }

private fun OpenUIObject.withEntries(other: OpenUIObject): OpenUIObject =
    with(*other.keys.map { it to other[it]!! }.toTypedArray())

private fun toolSection(options: PromptOptions): String = buildString {
    appendLine("## Tools")
    appendLine("Use name = Query(tool, args, defaults, refreshSeconds?) for live reads.")
    appendLine("Use name = Mutation(tool, args) and @Run(name) for writes. Read name.status, name.data, and name.error.")
    appendLine("Queries start after the stream and rerun when their inputs change. A failed mutation stops its action sequence.")
    options.tools.forEach { appendLine("- $it") }
    for (tool in options.toolSpecs) {
        appendLine("- ${tool.name}")
        tool.description?.let { appendLine("  $it") }
        appendLine("  Input schema: ${tool.inputSchema.toJson()}")
        appendLine("  Output schema: ${tool.outputSchema.toJson()}")
        if (tool.annotations.size > 0) appendLine("  Annotations: ${tool.annotations.toJson()}")
    }
}.trimEnd()
