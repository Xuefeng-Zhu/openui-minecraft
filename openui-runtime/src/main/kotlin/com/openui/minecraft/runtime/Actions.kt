package com.openui.minecraft.runtime

import com.openui.lang.ActionStep
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.RefType
import java.util.concurrent.CompletableFuture

/** An event delivered to the host with the form state at the instant the step ran. */
public data class ActionEvent(
    public val type: String,
    public val humanFriendlyMessage: String,
    public val params: OpenUIObject,
    public val formName: String?,
    public val formState: OpenUIObject,
)

internal class Actions(
    private val session: OpenUISession,
    private val emit: (ActionEvent) -> Unit,
) {
    private val running = LinkedHashSet<CompletableFuture<Boolean>>()

    fun stop() {
        val plans = running.toList()
        running.clear()
        plans.forEach { it.complete(false) }
    }

    fun run(steps: List<ActionStep>, origin: RenderNode): CompletableFuture<Boolean> {
        val completion = CompletableFuture<Boolean>()
        running += completion
        resume(steps.iterator(), origin, completion)
        return completion
    }

    private fun resume(steps: Iterator<ActionStep>, origin: RenderNode, completion: CompletableFuture<Boolean>) {
        try {
            while (completion in running && steps.hasNext()) {
                when (val step = steps.next()) {
                    is ActionStep.SetState -> session.runSet(step)
                    is ActionStep.Reset -> session.resetState(step.targets)
                    is ActionStep.Run -> {
                        if (step.refType == RefType.Mutation) {
                            session.runMutation(step.statementId) { success ->
                                if (success) resume(steps, origin, completion) else finish(completion, false)
                            }
                            return
                        }
                        session.retryQuery(step.statementId)
                    }
                    is ActionStep.ContinueConversation -> {
                        val params = step.context?.takeUnless { it.isNull }?.let { OpenUIObject.of("context" to it) }
                        event("continue_conversation", step.message, params ?: OpenUIObject.Empty, origin)
                    }
                    is ActionStep.OpenUrl -> event("open_url", "", OpenUIObject.of("url" to OpenUIValue.of(step.url)), origin)
                    is ActionStep.Custom -> event(step.name, "", step.params, origin)
                    is ActionStep.Unknown -> Unit
                }
            }
            finish(completion, true)
        } catch (failure: Exception) {
            running.remove(completion)
            completion.completeExceptionally(failure)
        }
    }

    private fun finish(completion: CompletableFuture<Boolean>, success: Boolean) {
        if (running.remove(completion)) completion.complete(success)
    }

    private fun event(type: String, message: String, params: OpenUIObject, origin: RenderNode) {
        emit(ActionEvent(type, message, params, origin.formName, session.formPayload(origin)))
    }
}
