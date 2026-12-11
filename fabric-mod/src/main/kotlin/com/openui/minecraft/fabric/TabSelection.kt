package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.NodeIdentity
import com.openui.minecraft.runtime.RenderFrame
import com.openui.minecraft.runtime.RenderNode

internal data class TabButtonKey(val group: NodeIdentity, val value: String)

internal fun RenderNode.tabItems(): Map<String, RenderNode> = buildMap {
    for (item in children) {
        if (item.slot.firstOrNull() != "items" || item.identity.componentType != "TabItem") continue
        val value = item.element.props["value"]?.stringOrNull() ?: continue
        putIfAbsent(value, item)
    }
}

internal class TabSelection(private val changed: () -> Unit) {
    private val values = mutableMapOf<NodeIdentity, String>()

    fun retain(frame: RenderFrame) {
        values.keys.removeIf { frame.node(it) == null }
    }

    fun active(group: RenderNode): String? {
        val items = group.tabItems()
        val selected = values[group.identity]
        if (selected in items) return selected
        values.remove(group.identity)
        return items.keys.firstOrNull()
    }

    fun select(group: RenderNode, value: String) {
        if (value in group.tabItems() && value != active(group)) {
            values[group.identity] = value
            changed()
        }
    }

    fun move(group: RenderNode, from: String, direction: Int): String? {
        val items = group.tabItems().keys.toList()
        val index = items.indexOf(from)
        if (index < 0) return null
        return items[Math.floorMod(index + direction, items.size)].also { select(group, it) }
    }
}
