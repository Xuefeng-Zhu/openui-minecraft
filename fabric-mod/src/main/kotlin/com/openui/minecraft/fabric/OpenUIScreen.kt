package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.NodeIdentity
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RenderFrame
import com.openui.minecraft.runtime.RenderNode
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/** Native screen for one session. Open, feed, and interact with it on the Minecraft client thread. */
public class OpenUIScreen(
    public val session: OpenUISession = OpenUISession(),
    private val registry: MinecraftRendererRegistry = MinecraftRendererRegistry.defaults(),
    private val theme: OpenUITheme = OpenUITheme(),
    private val onTick: (OpenUISession) -> Unit = {},
    private val status: () -> String = { "" },
) : Screen(Component.literal("OpenUI")) {
    private data class PositionedWidget(val widget: AbstractWidget, val top: Int)
    private val widgets = RetainedWidgets<NodeIdentity, AbstractWidget>()
    private val failedWidgets = mutableSetOf<AbstractWidget>()
    private var positioned = emptyList<PositionedWidget>()
    private var pending: RenderFrame? = session.frame
    private val subscription = session.subscribe { pending = it }
    private var layout: MinecraftLayout? = null
    private var scroll = 0
    private var closed = false
    internal var showingConfirmation: Boolean = false

    private val contentWidth: Int get() = (width - 24).coerceIn(1, 420)
    private val left: Int get() = (width - contentWidth) / 2
    private val top: Int get() = 30
    private val bottom: Int get() = (height - 23).coerceAtLeast(top + 1)
    private val maxScroll: Int get() = ((layout?.height ?: 0) - (bottom - top)).coerceAtLeast(0)

    override fun init() {
        reconcile(session.frame)
    }

    override fun repositionElements() {
        reconcile(session.frame)
        revealFocus()
    }

    override fun tick() {
        if (closed) return
        onTick(session)
        session.tick()
        flushFrame()
    }

    private fun flushFrame() {
        pending?.let(::reconcile)
    }

    override fun isPauseScreen(): Boolean = false

    override fun removed() {
        if (!showingConfirmation) closeSession()
    }

    internal fun closeSession() {
        if (closed) return
        closed = true
        subscription.close()
        session.close()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        flushFrame()
        graphics.centeredText(font, title, width / 2, 11, theme.text)
        graphics.fill(left, top - 2, left + contentWidth, top - 1, theme.border)
        graphics.enableScissor(left, top, left + contentWidth, bottom)
        try {
            layout?.let { paint(it, graphics, left, top - scroll) }
            positioned.forEach { (widget) ->
                if (widget.y + widget.height <= top || widget.y >= bottom) return@forEach
                if (widget !in failedWidgets) {
                    try {
                        widget.extractRenderState(graphics)
                    } catch (failure: Exception) {
                        failedWidgets += widget
                        widget.active = false
                        if (widget === focused) clearFocus()
                        rendererLog.warn("Could not draw an OpenUI widget", failure)
                    }
                }
                if (widget in failedWidgets) {
                    graphics.text(font, "[Control unavailable]", widget.x, widget.y, theme.error, false)
                }
            }
        } finally {
            graphics.disableScissor()
        }
        if (maxScroll > 0) {
            val track = bottom - top
            val thumb = (track.toLong() * track / (track + maxScroll)).toInt().coerceIn(minOf(8, track), track)
            val start = top + (track - thumb).toLong().times(scroll).div(maxScroll).toInt()
            val edge = left + contentWidth + 3
            graphics.fill(edge, top, edge + 2, bottom, theme.inset)
            graphics.fill(edge, start, edge + 2, start + thumb, theme.muted)
        }
        val message = status()
        if (message.isNotEmpty()) graphics.centeredText(font, message, width / 2, height - 14, theme.muted)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (!inViewport(event.x(), event.y())) return false
        return super.mouseClicked(event, doubleClick).also { flushFrame() }
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        if (!inViewport(x, y)) return false
        if (super.mouseScrolled(x, y, scrollX, scrollY)) return true
        val before = scroll
        scrollTo(scroll - (scrollY * theme.controlHeight).roundToInt())
        return before != scroll
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val previous = focused
        val handled = super.keyPressed(event)
        if (!closed) {
            flushFrame()
            if (focused !== previous) revealFocus()
        }
        return handled
    }

    private fun inViewport(x: Double, y: Double): Boolean =
        x >= left && x < left + contentWidth && y >= top && y < bottom

    private fun revealFocus() {
        val entry = positioned.firstOrNull { it.widget === focused } ?: return
        val available = bottom - top
        when {
            entry.top < scroll -> scrollTo(entry.top)
            entry.top + entry.widget.height > scroll + available ->
                scrollTo(minOf(entry.top, entry.top + entry.widget.height - available))
        }
    }

    private fun scrollTo(offset: Int) {
        scroll = offset.coerceIn(0, maxScroll)
        positioned.forEach { (widget, y) -> widget.y = top + y - scroll }
    }

    private fun reconcile(frame: RenderFrame) {
        pending = null
        layout = frame.tree?.let { measure(frame, it, contentWidth) }
        val arranged = mutableListOf<PositionedWidget>()
        layout?.let { arrange(it, left, 0, contentWidth, arranged) }
        widgets.finish(::addWidget) { widget ->
            if (focused === widget) clearFocus()
            removeWidget(widget)
            failedWidgets.remove(widget)
        }
        positioned = arranged
        scrollTo(scroll)
    }

    private fun measure(frame: RenderFrame, node: RenderNode, width: Int): MinecraftLayout {
        val type = node.identity.componentType
        val context = MinecraftRenderContext(node, frame, width, font, theme, session) { child, available ->
            measure(frame, child, available)
        }
        val renderer = registry[type] ?: return context.text("[$type]", theme.muted)
        return try {
            val box = renderer.measure(context)
            var failed = false
            MinecraftLayout(box.height, { graphics, x, y ->
                if (!failed) {
                    try {
                        box.paint(graphics, x, y)
                    } catch (failure: Exception) {
                        failed = true
                        rendererLog.warn("Could not draw OpenUI component {}", type, failure)
                    }
                }
                if (failed) graphics.text(font, "[$type unavailable]", x, y, theme.error, false)
            }, box.children, box.control)
        } catch (failure: Exception) {
            rendererLog.warn("Could not measure OpenUI component {}", type, failure)
            context.text("[$type unavailable]", theme.error)
        }
    }

    private fun arrange(
        box: MinecraftLayout, x: Int, y: Int, width: Int, arranged: MutableList<PositionedWidget>,
    ) {
        box.control?.let { control ->
            try {
                val widget = widgets.use(control.identity, control.create) {
                    if (it.width != width || it.height != box.height) it.setSize(width, box.height)
                    if (it.x != x) it.x = x
                    it.setTabOrderGroup(arranged.size)
                    control.update(it)
                    if (it in failedWidgets) it.active = false
                }
                arranged += PositionedWidget(widget, y)
            } catch (failure: Exception) {
                rendererLog.warn("Could not update OpenUI widget {}", control.identity.componentType, failure)
            }
        }
        box.children.forEach { arrange(it.layout, x + it.x, y + it.y, it.width, arranged) }
    }

    private fun paint(box: MinecraftLayout, graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        if (y >= bottom || y + box.height <= top) return
        box.paint(graphics, x, y)
        box.children.forEach { paint(it.layout, graphics, x + it.x, y + it.y) }
    }
}
