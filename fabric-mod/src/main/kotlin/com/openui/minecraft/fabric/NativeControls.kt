package com.openui.minecraft.fabric

import com.openui.lang.OpenUIInternalApi
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.ReactiveAssign
import com.openui.minecraft.runtime.FieldSpec
import com.openui.minecraft.runtime.RenderNode
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.MultiLineEditBox
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence

@OptIn(OpenUIInternalApi::class)
internal fun MinecraftRenderContext.value(name: String): OpenUIValue? {
    val value = prop(name)
    return if (value is ReactiveAssign) frame.state[value.target] else value
}

internal fun MinecraftRenderContext.actionButton(label: String): MinecraftLayout {
    if (label.isEmpty()) return MinecraftLayout(0)
    val owner = session
    val id = node.identity
    val labelProp = if (id.componentType == "ListItem") "actionLabel" else "label"
    val height = when (string("size")) {
        "extra-small" -> theme.controlHeight - 4
        "small" -> theme.controlHeight - 2
        "large" -> theme.controlHeight + 4
        else -> theme.controlHeight
    }
    return widget(height, {
        Button.builder(Component.literal(label)) {
            val currentLabel = owner.frame.node(id)?.element?.props?.get(labelProp)?.stringOrNull()
            if (currentLabel != null) owner.press(id, currentLabel)
        }.build()
    }) {
        it.message = Component.literal(label).apply {
            if (string("type") == "destructive") withStyle(ChatFormatting.RED)
        }
        it.active = frame.actionsEnabled
    }
}

internal fun textField(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val owner = session
    val id = node.identity
    val spec = FieldSpec(if (id.componentType == "Input") "input" else id.componentType)
    val multiline = id.componentType == "TextArea"
    val placeholder = string("placeholder")
    val label = Component.literal(string("name").ifEmpty { id.componentType })
    val height = if (multiline) {
        val rows = prop("rows")?.numberOrNull()?.toInt()?.coerceIn(2, 12) ?: 3
        rows * (font.lineHeight + 1) + theme.padding
    } else theme.controlHeight
    val enabled = owner.mountField(id, spec)
    val value = owner.fieldValue(id, spec)?.stringOrNull().orEmpty()
    val edit: (String) -> Unit = { new ->
        if (owner.fieldValue(id, spec)?.stringOrNull().orEmpty() != new) {
            owner.editField(id, spec, OpenUIValue.of(new))
        }
    }
    val editor = widget(height, {
        if (multiline) {
            MultiLineEditBox.builder().setPlaceholder(Component.literal(placeholder))
                .setTextColor(theme.text).build(font, width, height, label).apply {
                    setCharacterLimit(4096)
                    setValueListener(edit)
                }
        } else {
            val password = {
                owner.frame.node(id)?.element?.props?.get("type")?.stringOrNull() == "password"
            }
            object : EditBox(font, width, height, label) {
                override fun createNarrationMessage() =
                    if (password()) Component.translatable("gui.narrate.editBox", message, "•".repeat(getValue().length))
                    else super.createNarrationMessage()
            }.apply {
                setMaxLength(4096)
                setTextColor(theme.text)
                addFormatter { text, _ ->
                    if (password()) FormattedCharSequence.forward("•".repeat(text.length), net.minecraft.network.chat.Style.EMPTY)
                    else null
                }
                setResponder(edit)
            }
        }
    }) { widget ->
        widget.active = enabled
        widget.message = label
        when (widget) {
            is EditBox -> {
                widget.setHint(Component.literal(placeholder))
                if (widget.value != value) widget.value = value
            }
            is MultiLineEditBox -> if (widget.value != value) widget.setValue(value)
        }
    }
    // Vanilla draws the multiline character counter below the editor's bounds.
    if (multiline) column(editor, MinecraftLayout(font.lineHeight + 4), gap = 0) else editor
}

private fun RenderNode.options(): List<Pair<String, String>> = children.mapNotNull { item ->
    if (item.identity.componentType != "SelectItem") return@mapNotNull null
    val value = item.element.props["value"]?.stringOrNull() ?: return@mapNotNull null
    value to (item.element.props["label"]?.stringOrNull() ?: value)
}

internal fun select(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val owner = session
    val id = node.identity
    val spec = FieldSpec("Select")
    val enabled = owner.mountField(id, spec)
    val options = node.options()
    val value = owner.fieldValue(id, spec)?.stringOrNull()
    val label = options.firstOrNull { it.first == value }?.second
        ?: string("placeholder").ifEmpty { "Select an option" }
    val name = string("name")
    widget(theme.controlHeight, {
        Button.builder(Component.literal(label)) {
            val current = owner.frame.node(id)?.options().orEmpty()
            if (current.isNotEmpty()) {
                val selected = owner.fieldValue(id, spec)?.stringOrNull()
                val index = current.indexOfFirst { it.first == selected }
                owner.editField(id, spec, OpenUIValue.of(current[(index + 1) % current.size].first))
            }
        }.createNarration { message -> Component.literal("$name: ").append(message.get()) }.build()
    }) {
        it.message = Component.literal("$label  ›")
        it.active = enabled && options.isNotEmpty()
    }
}

private fun RenderNode.toggleDefaults(): List<Pair<String, OpenUIValue>> = children.mapNotNull { item ->
    val name = item.element.props["name"]?.stringOrNull() ?: return@mapNotNull null
    name to OpenUIValue.of(item.element.props["defaultChecked"]?.boolOrNull() == true)
}

internal fun toggleGroup(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val owner = session
    val id = node.identity
    val spec = FieldSpec(id.componentType)
    val enabled = owner.mountField(id, spec)
    val checked = owner.fieldValue(id, spec) as? OpenUIObject
    val defaults = node.toggleDefaults().toMap()
    val parts = children("items").mapNotNull { item ->
        val props = item.element.props
        val itemId = item.identity
        val name = props["name"]?.stringOrNull() ?: return@mapNotNull null
        val label = props["label"]?.stringOrNull()?.ifEmpty { name } ?: name
        val on = (checked?.get(name) ?: defaults[name])?.boolOrNull() == true
        val state = if (on) "On" else "Off"
        val button = widgetFor(itemId, theme.controlHeight, {
            Button.builder(Component.empty()) {
                val group = owner.frame.node(id) ?: return@builder
                val current = owner.fieldValue(id, spec) as? OpenUIObject
                val values = group.toggleDefaults().toMap().toMutableMap()
                current?.keys?.forEach { key -> current[key]?.let { values[key] = it } }
                val key = owner.frame.node(itemId)?.element?.props?.get("name")?.stringOrNull()
                    ?: return@builder
                values[key] = OpenUIValue.of(values[key]?.boolOrNull() != true)
                owner.editField(id, spec, OpenUIObject(values.toList()))
            }.build()
        }) {
            it.message = Component.literal("$label: $state")
            it.active = enabled
        }
        column(button, text(props["description"]?.stringOrNull().orEmpty(), theme.muted), gap = 2)
    }
    column(*parts.toTypedArray())
}
