package com.openui.minecraft.fabric

import com.mojang.blaze3d.platform.InputConstants
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIInternalApi
import com.openui.lang.OpenUIValue
import com.openui.lang.ReactiveAssign
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSource
import com.openui.minecraft.runtime.NodeIdentity
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RenderFrame
import com.openui.minecraft.runtime.RenderNode
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/** Native screen for one session. Open, feed, and interact with it on the Minecraft client thread. */
public class OpenUIScreen @JvmOverloads constructor(
    public val session: OpenUISession = OpenUISession(),
    private val registry: MinecraftRendererRegistry = MinecraftRendererRegistry.defaults(),
    private val theme: OpenUITheme = OpenUITheme(),
    private val onTick: (OpenUISession) -> Unit = {},
    private val status: () -> String = { "" },
    private val onClose: () -> Unit = {},
    private val onRenderErrors: (List<OpenUIError>) -> Unit = {},
) : Screen(Component.literal("OpenUI")) {
    private data class PositionedWidget(val widget: AbstractWidget, val top: Int, val identity: Any, val owner: NodeIdentity?)
    private data class RetryControl(val id: String)
    private val widgets = RetainedWidgets<Any, AbstractWidget>()
    private val failedActivity = mutableMapOf<AbstractWidget, Boolean>()
    private val widgetErrors = linkedMapOf<Any, OpenUIError>()
    private val retainedWidgetActivity = mutableMapOf<AbstractWidget, Boolean>()
    private var lastRoot: MinecraftLayout? = null
    private val lastPainted = mutableMapOf<NodeIdentity, MinecraftLayout>()
    private val paintFailures = mutableMapOf<NodeIdentity, RenderFrame>()
    private val renderErrors = linkedMapOf<NodeIdentity, OpenUIError>()
    private val missingRenderers = linkedMapOf<NodeIdentity, OpenUIError>()
    private var reportedRenderErrors = emptyList<OpenUIError>()
    private var layoutFrame = session.frame
    private var positioned = emptyList<PositionedWidget>()
    private var pending: RenderFrame? = session.frame
    private val galleryPages = mutableMapOf<NodeIdentity, Int>()
    private val dismissAt = mutableMapOf<NodeIdentity, Long>()
    private val tabSelection = TabSelection { pending = session.frame }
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
        dismissCallouts()
        flushFrame()
    }

    @OptIn(OpenUIInternalApi::class)
    private fun dismissCallouts() {
        val now = System.nanoTime()
        for (id in dismissAt.filterValues { now >= it }.keys) {
            dismissAt.remove(id)
            val binding = session.frame.node(id)?.element?.props?.get("visible") as? ReactiveAssign ?: continue
            session.setState(binding.target, OpenUIValue.of(false))
        }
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
        // Calling onClose() here would re-enter Screen.onClose() during removal.
        onClose.invoke()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        flushFrame()
        graphics.centeredText(font, title, width / 2, 11, theme.text)
        graphics.fill(left, top - 5, left + contentWidth, top - 4, theme.border)
        graphics.enableScissor(left, top, left + contentWidth, bottom)
        try {
            layout?.let { paint(it, graphics, left, top - scroll) }
            // A painter may reject its layout after measurement. Restore its retained controls too.
            if (pending != null) flushFrame()
            positioned.forEach { (widget, _, key, owner) ->
                if (widget.y + widget.height <= top || widget.y >= bottom) return@forEach
                try {
                    failedActivity.remove(widget)?.let { widget.active = it }
                    widget.extractRenderState(graphics)
                    widgetErrors.remove(key)
                } catch (failure: Exception) {
                    failedActivity[widget] = widget.active
                    widget.active = false
                    if (widget === focused) clearFocus()
                    widgetFailure(key, owner, "draw", failure)
                    graphics.text(font, "[Control unavailable]", widget.x, widget.y, theme.error, false)
                }
            }
        } finally {
            graphics.disableScissor()
        }
        reportRenderErrors()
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
        if (navigateTabs(event)) return true
        val previous = focused
        val handled = super.keyPressed(event)
        if (!closed) {
            flushFrame()
            if (focused !== previous) revealFocus()
        }
        return handled
    }

    private fun navigateTabs(event: KeyEvent): Boolean {
        val direction = when (event.key()) {
            InputConstants.KEY_LEFT -> -1
            InputConstants.KEY_RIGHT -> 1
            else -> return false
        }
        val current = positioned.firstOrNull { it.widget === focused }?.identity as? TabButtonKey ?: return false
        val group = session.frame.node(current.group) ?: return false
        val next = tabSelection.move(group, current.value, direction) ?: return false
        flushFrame()
        val destination = positioned.firstOrNull { it.identity == TabButtonKey(current.group, next) }
        destination?.let { setFocused(it.widget) }
        revealFocus()
        return true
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
        layoutFrame = frame
        if (frame.tree == null) lastRoot = null
        lastPainted.keys.removeIf { frame.node(it) == null }
        paintFailures.entries.removeIf { (id, failedFrame) -> failedFrame !== frame || frame.node(id) == null }
        renderErrors.keys.removeIf { frame.node(it) == null }
        missingRenderers.keys.removeIf { frame.node(it) == null }
        tabSelection.retain(frame)
        galleryPages.keys.removeIf { frame.node(it) == null }
        dismissAt.keys.removeIf { frame.node(it) == null }
        val content = frame.tree?.let { measure(frame, it, contentWidth) }
        layout = withQueryFeedback(frame, content)
        val arranged = mutableListOf<PositionedWidget>()
        val controls = mutableSetOf<Any>()
        layout?.let { arrange(it, left, 0, contentWidth, arranged, controls) }
        widgetErrors.keys.retainAll(controls)
        widgets.finish(::addWidget) { widget ->
            if (focused === widget) clearFocus()
            removeWidget(widget)
            failedActivity.remove(widget)
            retainedWidgetActivity.remove(widget)
        }
        positioned = arranged
        scrollTo(scroll)
        reportRenderErrors()
    }

    private fun withQueryFeedback(frame: RenderFrame, content: MinecraftLayout?): MinecraftLayout? {
        val feedback = queryFeedback(frame)
        if (feedback.isEmpty()) return content
        var y = 0
        val parts = buildList {
            for (item in feedback) {
                val retryWidth = if (item.canRetry) minOf(68, contentWidth / 2) else 0
                val labelWidth = (contentWidth - retryWidth - theme.spacing).coerceAtLeast(1)
                val lines = font.split(Component.literal(item.message), labelWidth)
                val rowHeight = maxOf(theme.controlHeight, lines.size * font.lineHeight)
                val color = if (item.canRetry) theme.error else theme.muted
                val label = MinecraftLayout(rowHeight) { graphics, x, top ->
                    lines.forEachIndexed { index, line ->
                        graphics.text(font, line, x, top + index * font.lineHeight + 3, color, false)
                    }
                }
                add(Placement(label, 0, y, labelWidth))
                if (item.canRetry) {
                    val control = Control(RetryControl(item.id), {
                        Button.builder(Component.literal("Retry")) {
                            queryFeedback(session.frame).firstOrNull { it.id == item.id }?.retry(session)
                        }.createNarration { message -> Component.literal("${item.id}: ").append(message.get()) }.build()
                    }, {})
                    val button = MinecraftLayout(theme.controlHeight, { _, _, _ -> }, emptyList(), control)
                    add(Placement(button, contentWidth - retryWidth, y, retryWidth))
                }
                y += rowHeight + theme.spacing
            }
            if (content != null) add(Placement(content, 0, y, contentWidth))
        }
        return MinecraftLayout(y + (content?.height ?: 0), { _, _, _ -> }, parts)
    }

    @OptIn(OpenUIInternalApi::class)
    private fun measure(frame: RenderFrame, node: RenderNode, width: Int): MinecraftLayout {
        val id = node.identity
        val type = id.componentType
        // A replacement root has a new identity. Keep its predecessor inert until a successful paint.
        if (node === frame.tree && id !in lastPainted) {
            lastRoot?.takeIf { it.component?.width == width }?.let { previous ->
                lastPainted[id] = MinecraftLayout(previous.height, previous.paint, previous.children,
                    previous.control, MeasuredComponent(id, width))
            }
        }
        val context = MinecraftRenderContext(node, frame, width, font, theme, session, tabSelection,
            galleryPages[id] ?: 0, { page ->
                galleryPages[id] = page
                pending = session.frame
            }) { child, available ->
            measure(frame, child, available)
        }
        if (type == "Callout") {
            if (context.prop("visible") is ReactiveAssign && context.value("visible")?.boolOrNull() == true) {
                dismissAt.putIfAbsent(id, System.nanoTime() + 3_000_000_000L)
            } else dismissAt.remove(id)
        }
        val renderer = registry[type] ?: run {
            registry.missingRenderer(node)?.let { missingRenderers.putIfAbsent(id, it) }
            return context.text("[$type]", theme.muted)
        }
        val component = MeasuredComponent(id, width)
        if (paintFailures[id] === frame) return retainedLayout(component) ?: context.text("[$type unavailable]", theme.error)
        return try {
            val box = renderer.measure(context)
            MinecraftLayout(box.height, box.paint, box.children, box.control, component)
        } catch (failure: Exception) {
            recordRenderError(id, failure)
            retainedLayout(component) ?: context.text("[$type unavailable]", theme.error)
        }
    }

    private fun retainedLayout(component: MeasuredComponent): MinecraftLayout? =
        lastPainted[component.identity]?.takeIf { it.component == component }

    private fun recordRenderError(id: NodeIdentity, failure: Exception) {
        if (id in renderErrors) return
        renderErrors[id] = OpenUIError(OpenUIErrorSource.Runtime, OpenUIErrorCode.RenderError,
            "Component ${id.componentType} render failed: ${failure.message ?: failure.javaClass.simpleName}",
            id.statementId, id.componentType)
        rendererLog.warn("Could not render OpenUI component {}", id.componentType, failure)
    }

    private fun widgetFailure(key: Any, owner: NodeIdentity?, phase: String, failure: Exception) {
        if (key in widgetErrors) return
        widgetErrors[key] = OpenUIError(OpenUIErrorSource.Runtime, OpenUIErrorCode.RenderError,
            "Widget $phase failed: ${failure.message ?: failure.javaClass.simpleName}", owner?.statementId, owner?.componentType)
        rendererLog.warn("Could not $phase OpenUI widget {}", key, failure)
        // Retry a failed update once even if no session frame arrives. Draws retry every paint.
        if (phase == "update" && pending == null) pending = layoutFrame
    }

    private fun reportRenderErrors() {
        val current = missingRenderers.values + renderErrors.values + widgetErrors.values
        if (current == reportedRenderErrors) return
        reportedRenderErrors = current
        onRenderErrors(current)
    }

    private fun arrange(
        box: MinecraftLayout, x: Int, y: Int, width: Int, arranged: MutableList<PositionedWidget>,
        controls: MutableSet<Any>, stale: Boolean = false, parent: NodeIdentity? = null,
    ) {
        val component = box.component
        val owner = component?.identity ?: parent
        val retained = stale || (component != null && component.identity in renderErrors && retainedLayout(component) === box)
        box.control?.let { control ->
            controls += control.identity
            try {
                val widget = widgets.use(control.identity, control.create) {
                    failedActivity.remove(it)?.let { active -> it.active = active }
                    if (it.width != width || it.height != box.height) it.setSize(width, box.height)
                    if (it.x != x) it.x = x
                    it.setTabOrderGroup(arranged.size)
                    if (retained) {
                        retainedWidgetActivity.putIfAbsent(it, it.active)
                    } else {
                        retainedWidgetActivity.remove(it)?.let { active -> it.active = active }
                        control.update(it)
                    }
                    if (retained || control.identity in widgetErrors) {
                        if (!retained) failedActivity[it] = it.active
                        it.active = false
                    }
                }
                arranged += PositionedWidget(widget, y, control.identity, owner)
            } catch (failure: Exception) {
                widgetFailure(control.identity, owner, "update", failure)
            }
        }
        box.children.forEach { arrange(it.layout, x + it.x, y + it.y, it.width, arranged, controls, retained, owner) }
    }

    private fun paint(box: MinecraftLayout, graphics: GuiGraphicsExtractor, x: Int, y: Int, stale: Boolean = false) {
        if (y >= bottom || y + box.height <= top) return
        val component = box.component
        val id = component?.identity
        val retained = stale || (component != null && component.identity in renderErrors && retainedLayout(component) === box)
        try {
            box.paint(graphics, x, y)
            box.children.forEach { paint(it.layout, graphics, x + it.x, y + it.y, retained) }
        } catch (failure: Exception) {
            if (component == null) throw failure
            val failed = component.identity
            recordRenderError(failed, failure)
            if (!retained) {
                paintFailures[failed] = layoutFrame
                if (pending == null) pending = layoutFrame
                val fallback = retainedLayout(component)
                if (fallback != null && fallback !== box) {
                    paint(fallback, graphics, x, y, stale = true)
                    return
                }
            }
            graphics.text(font, "[${failed.componentType} unavailable]", x, y, theme.error, false)
            return
        }
        if (id != null && !retained) {
            if (id === layoutFrame.tree?.identity) lastRoot = box
            lastPainted[id] = box
            renderErrors.remove(id)
        }
    }
}
