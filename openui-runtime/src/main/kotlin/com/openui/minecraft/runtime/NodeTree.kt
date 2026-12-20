package com.openui.minecraft.runtime

import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue

internal class NodeTree(private val formNameProps: Map<String, String>) {
    private data class Scope(val name: String, val identity: NodeIdentity)

    /**
     * A node's place in the tree: its parent's key, then its label and type with an occurrence
     * count among that parent's children. Scoping the count to the parent keeps a reused reference
     * on its retained widget when another copy streams in under an earlier sibling.
     */
    private data class Key(val parent: Key?, val label: String, val type: String, val occurrence: Int)

    private var retained = emptyMap<Key, NodeIdentity>()

    fun clear() {
        retained = emptyMap()
    }

    data class Snapshot(
        val root: RenderNode?,
        val byIdentity: Map<NodeIdentity, RenderNode>,
        val byStatement: Map<String, RenderNode>,
    )

    fun build(root: OpenUIElement?): Snapshot {
        val next = LinkedHashMap<Key, NodeIdentity>()
        val nodes = LinkedHashMap<NodeIdentity, RenderNode>()
        val counts = HashMap<Triple<Key?, String, String>, Int>()
        val first = LinkedHashMap<String, RenderNode>()

        fun project(element: OpenUIElement, parent: Key?, form: Scope?, slot: List<String>, fallback: String): RenderNode {
            val id = element.statementId
            val label = id ?: element.componentId ?: fallback
            val type = element.typeName
            val occurrence = counts.merge(Triple(parent, label, type), 1, Int::plus)!! - 1
            val key = Key(parent, label, type, occurrence)
            val identity = retained[key] ?: NodeIdentity(id, type)
            next[key] = identity
            val childForm = formNameProps[type]?.let { element.props[it].text() }?.let { Scope(it, identity) } ?: form
            val children = mutableListOf<RenderNode>()

            fun collect(value: OpenUIValue, path: List<String>) {
                when (value) {
                    is OpenUIElement -> children += project(value, key, childForm, path, "$label#$occurrence/${path.joinToString("/")}")
                    is OpenUIArray -> value.items.forEachIndexed { index, item -> collect(item, path + index.toString()) }
                    is OpenUIObject -> value.keys.forEach { name -> collect(value[name]!!, path + name) }
                    else -> Unit
                }
            }

            element.props.keys.forEach { name -> collect(element.props[name]!!, listOf(name)) }
            return RenderNode(identity, element, slot, form?.name, form?.identity, children.toList()).also { node ->
                nodes[identity] = node
            }
        }

        fun index(node: RenderNode) {
            node.identity.statementId?.let { first.putIfAbsent(it, node) }
            node.children.forEach(::index)
        }

        val tree = root?.let { project(it, null, null, emptyList(), "root") }
        tree?.let(::index)
        retained = next
        return Snapshot(tree, nodes.toMap(), first.toMap())
    }
}
