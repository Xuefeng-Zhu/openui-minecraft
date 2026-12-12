package com.openui.minecraft.runtime

import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIObject

/** A retained component occurrence. Identity uses reference equality within a session. */
public class NodeIdentity internal constructor(
    public val statementId: String?,
    public val componentType: String,
)

/** One evaluated component in the render tree. [slot] traces its path in its parent's props. */
public class RenderNode internal constructor(
    public val identity: NodeIdentity,
    public val element: OpenUIElement,
    public val slot: List<String>,
    public val formName: String?,
    internal val formIdentity: NodeIdentity?,
    public val children: List<RenderNode>,
)

/** An evaluated view of the current source, state, and tool lifecycles. */
public class RenderFrame internal constructor(
    public val tree: RenderNode?,
    public val state: OpenUIObject,
    public val stateDefaults: OpenUIObject,
    public val streaming: Boolean,
    /** Whether the response can dispatch actions and run tools. */
    public val actionsEnabled: Boolean,
    public val incomplete: Boolean,
    public val unresolved: List<String>,
    public val orphans: List<String>,
    public val errors: List<OpenUIError>,
    public val queries: Map<String, QueryState>,
    public val fieldErrors: Map<NodeIdentity, String>,
    private val byIdentity: Map<NodeIdentity, RenderNode>,
    private val byStatement: Map<String, RenderNode>,
) {
    /** The evaluated root with positional arrays and named props. */
    public val root: OpenUIElement? get() = tree?.element

    /** Looks up the first visible occurrence of a statement. */
    public fun node(statementId: String): RenderNode? = byStatement[statementId]

    /** Looks up the current node behind a retained widget. */
    public fun node(identity: NodeIdentity): RenderNode? = byIdentity[identity]
}
