package com.openui.minecraft.fabric

import com.mojang.blaze3d.platform.InputConstants
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.FieldSpec
import net.minecraft.client.gui.components.AbstractSliderButton
import net.minecraft.client.gui.components.Button
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.math.BigDecimal
import java.math.RoundingMode

internal fun imageGallery(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val images = prop("images").items().filterIsInstance<OpenUIObject>().mapNotNull { image ->
        val source = image["src"]?.stringOrNull()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        // Render resource-pack textures locally. Never fetch arbitrary URLs from a streamed program.
        val texture = Identifier.tryParse(source)?.takeIf { it.path.startsWith("textures/") }
        val caption = image["alt"]?.stringOrNull().orEmpty().ifEmpty { source }
        val size = minOf(width, 64)
        val picture = if (texture == null) MinecraftLayout(0) else MinecraftLayout(size) { graphics, x, y ->
            graphics.blit(texture, x, y, size, size, 0f, 1f, 0f, 1f)
        }
        column(picture, text(caption), text(image["details"]?.stringOrNull().orEmpty(), theme.muted), gap = 2)
    }
    if (images.size <= 2) return column(*images.toTypedArray())
    val last = images.lastIndex / 2
    val page = galleryPage.coerceIn(0, last)
    fun pageButton(label: String, direction: Int): MinecraftLayout =
        widgetFor(Triple(node.identity, page, label), theme.controlHeight, {
            Button.builder(Component.literal(label)) {
                changePage(page + direction)
            }.build()
        }) { it.active = page + direction in 0..last }
    column(*images.drop(page * 2).take(2).toTypedArray(),
        pageButton("Previous", -1), pageButton("Next", 1))
}

private class ScoreSlider : AbstractSliderButton(0, 0, 100, 20, Component.empty(), 0.0) {
    private var minimum = 0.0
    private var span = 1.0
    private var increment = 1.0
    private var caption = ""
    private var edit: (Double) -> Unit = {}

    fun bind(min: Double, max: Double, step: Double, label: String, current: Double, change: (Double) -> Unit) {
        minimum = min
        span = max - min
        increment = step
        caption = label
        edit = change
        value = ((current - min) / span).coerceIn(0.0, 1.0)
        updateMessage()
    }

    private fun score(): Double {
        val step = BigDecimal.valueOf(increment)
        val ticks = BigDecimal.valueOf(value * span).divide(step, 0, RoundingMode.HALF_UP)
        return (BigDecimal.valueOf(minimum) + ticks * step).toDouble().coerceIn(minimum, minimum + span)
    }

    override fun updateMessage() {
        message = Component.literal("$caption: ${OpenUIValue.of(score())}")
    }

    override fun applyValue() {
        val next = score()
        value = (next - minimum) / span
        edit(next)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val direction = when (event.key()) {
            InputConstants.KEY_LEFT -> -1
            InputConstants.KEY_RIGHT -> 1
            else -> return super.keyPressed(event)
        }
        if (!active) return false
        setValue(value + direction * increment / span)
        return true
    }
}

internal fun slider(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val min = prop("min")?.numberOrNull() ?: return MinecraftLayout(0)
    val max = prop("max")?.numberOrNull() ?: return MinecraftLayout(0)
    if (max <= min || !(max - min).isFinite()) return MinecraftLayout(0)
    val step = prop("step")?.numberOrNull()?.takeIf { it > 0 }
        ?: if (string("variant") == "discrete") 1.0 else (max - min) / 100
    val id = node.identity
    val spec = FieldSpec("Slider", valueProp = if (prop("value") == null) "defaultValue" else "value")
    val enabled = session.mountField(id, spec)
    val values = session.fieldValue(id, spec)?.items() ?: emptyList()
    val entries = values.ifEmpty { listOf(OpenUIValue.of(min)) }
    val label = string("label").ifEmpty { string("name") }
    val controls = entries.mapIndexedNotNull { index, entry ->
        val current = entry.numberOrNull() ?: return@mapIndexedNotNull null
        widgetFor(id to index, theme.controlHeight, ::ScoreSlider) { widget ->
            widget.active = enabled
            (widget as ScoreSlider).bind(min, max, step, label, current) { next ->
                val latest = session.fieldValue(id, spec).items().ifEmpty { entries }
                val updated = latest.mapIndexed { i, old -> if (i == index) OpenUIValue.of(next) else old }
                session.editField(id, spec, OpenUIArray(updated))
            }
        }
    }
    column(*controls.toTypedArray())
}
