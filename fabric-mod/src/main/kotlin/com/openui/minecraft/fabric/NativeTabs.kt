package com.openui.minecraft.fabric

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.Button
import net.minecraft.network.chat.Component

internal fun tabs(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val selection = tabSelection
    val owner = session
    val active = selection.active(node) ?: return MinecraftLayout(0)
    val items = node.tabItems()
    val horizontal = width / items.size >= 46
    val cell = if (horizontal) width / items.size else width
    val step = theme.controlHeight + theme.spacing
    val group = node.identity
    val headers = items.entries.mapIndexed { index, (value, item) ->
        val key = TabButtonKey(group, value)
        val control = Control(key, {
            Button.builder(Component.empty()) {
                owner.frame.node(group)?.let { selection.select(it, value) }
            }.build()
        }, { button ->
            val label = item.element.props["trigger"]?.stringOrNull() ?: value
            val message = Component.literal(fit(label, cell - 8))
            if (value == active) message.withStyle(ChatFormatting.UNDERLINE)
            button.message = message
        })
        val box = MinecraftLayout(theme.controlHeight, { _, _, _ -> }, emptyList(), control)
        Placement(box, if (horizontal) index * cell else 0, if (horizontal) 0 else index * step, cell)
    }
    val height = if (horizontal) theme.controlHeight else headers.last().y + theme.controlHeight
    val controls = MinecraftLayout(height, { _, _, _ -> }, headers)
    val content = items.getValue(active).children.filter { it.slot.firstOrNull() == "content" }
    column(controls, flow(content, row = false, gap = theme.spacing))
}
