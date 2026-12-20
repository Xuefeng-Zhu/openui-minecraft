package com.openui.minecraft.fabric

import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSeverity
import com.openui.lang.OpenUIErrorSource
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.NodeIdentity
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RenderFrame
import com.openui.minecraft.runtime.RenderNode
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import org.slf4j.LoggerFactory
import kotlin.math.ceil

/** ARGB colors and spacing in GUI pixels. */
public data class OpenUITheme(
    public val text: Int = 0xfff5f2ee.toInt(),
    public val muted: Int = 0xffc3bfc5.toInt(),
    public val panel: Int = 0xff252329.toInt(),
    public val inset: Int = 0xff19181d.toInt(),
    public val border: Int = 0xff615d66.toInt(),
    public val info: Int = 0xff94caff.toInt(),
    public val success: Int = 0xffa6dc86.toInt(),
    public val warning: Int = 0xffffd182.toInt(),
    public val error: Int = 0xffffa19b.toInt(),
    public val spacing: Int = 6,
    public val padding: Int = 9,
    public val controlHeight: Int = 20,
) {
    internal fun accent(variant: String): Int = when (variant) {
        "info" -> info
        "success" -> success
        "warning" -> warning
        "error", "danger" -> error
        else -> muted
    }
}

/** A measured component. Coordinates in [paint] are the arranged top-left corner. */
public class MinecraftLayout internal constructor(
    public val height: Int,
    internal val paint: (GuiGraphicsExtractor, Int, Int) -> Unit,
    internal val children: List<Placement>,
    internal val control: Control? = null,
    internal val component: MeasuredComponent? = null,
) {
    public constructor(height: Int, paint: (GuiGraphicsExtractor, Int, Int) -> Unit = { _, _, _ -> }) :
        this(height, paint, emptyList())
}

internal data class Placement(val layout: MinecraftLayout, val x: Int, val y: Int, val width: Int)

internal data class MeasuredComponent(val identity: NodeIdentity, val width: Int)

internal class Control(
    val identity: Any,
    val create: () -> AbstractWidget,
    val update: (AbstractWidget) -> Unit,
)

internal val rendererLog = LoggerFactory.getLogger("OpenUI renderer")

/** A renderer receives an evaluated node and measures it within the available width. */
public fun interface MinecraftComponentRenderer {
    public fun measure(context: MinecraftRenderContext): MinecraftLayout
}

public class MinecraftRendererRegistry {
    private val renderers = mutableMapOf<String, MinecraftComponentRenderer>()

    public fun register(type: String, renderer: MinecraftComponentRenderer): MinecraftRendererRegistry = apply {
        renderers[type] = renderer
    }

    internal operator fun get(type: String): MinecraftComponentRenderer? = renderers[type]

    /** A warning for a component this registry cannot draw, or null when it has a renderer. */
    internal fun missingRenderer(node: RenderNode): OpenUIError? =
        if (node.identity.componentType in renderers) null else OpenUIError(
            OpenUIErrorSource.Runtime, OpenUIErrorCode.RenderError,
            "Component ${node.identity.componentType} has no Minecraft renderer",
            node.identity.statementId, node.identity.componentType,
            hint = "Register a MinecraftComponentRenderer for this type.",
            severity = OpenUIErrorSeverity.Warning,
        )

    public companion object {
        public fun defaults(): MinecraftRendererRegistry = registerDefaults(MinecraftRendererRegistry())
    }
}

/** The available width, evaluated props, and layout primitives for a component. */
public class MinecraftRenderContext internal constructor(
    public val node: RenderNode,
    public val frame: RenderFrame,
    public val width: Int,
    public val font: Font,
    public val theme: OpenUITheme,
    internal val session: OpenUISession,
    internal val tabSelection: TabSelection,
    internal val galleryPage: Int,
    internal val changePage: (Int) -> Unit,
    private val measureNode: (RenderNode, Int) -> MinecraftLayout,
) {
    public fun prop(name: String): OpenUIValue? = node.element.props[name]

    public fun children(slot: String): List<RenderNode> = node.children.filter { it.slot.firstOrNull() == slot }

    public fun measure(child: RenderNode, width: Int = this.width): MinecraftLayout =
        measureNode(child, width.coerceAtLeast(1))

    public fun text(
        value: String,
        color: Int = theme.text,
        scale: Float = 1f,
        bold: Boolean = false,
        width: Int = this.width,
    ): MinecraftLayout {
        if (value.isEmpty()) return MinecraftLayout(0)
        val lines = font.split(Component.literal(value).withStyle(Style.EMPTY.withBold(bold)),
            (width / scale).toInt().coerceAtLeast(1))
        val lineHeight = font.lineHeight + 2
        return MinecraftLayout(ceil(lines.size * lineHeight * scale).toInt()) { graphics, x, y ->
            val pose = graphics.pose()
            pose.pushMatrix()
            try {
                pose.translate(x.toFloat(), y.toFloat())
                pose.scale(scale)
                lines.forEachIndexed { index, line ->
                    graphics.text(font, line, 0, index * lineHeight, color, true)
                }
            } finally {
                pose.popMatrix()
            }
        }
    }

    internal fun string(name: String): String = prop(name)?.stringOrNull().orEmpty()

    internal fun flow(
        children: List<RenderNode>,
        row: Boolean,
        gap: Int,
        padding: Int = 0,
        paint: (GuiGraphicsExtractor, Int, Int, Int) -> Unit = { _, _, _, _ -> },
    ): MinecraftLayout = flow(children, row, gap, padding, paint, ::measure)

    internal fun stackFlow(children: List<StackChild>, row: Boolean, gap: Int): MinecraftLayout =
        flow(children, row, gap, padding = 0, paint = { _, _, _, _ -> }) { child, cell ->
            when (child) {
                is StackChild.Component -> measure(child.node, cell)
                is StackChild.Text -> text(child.value, width = cell)
            }
        }

    private fun <T> flow(
        children: List<T>,
        row: Boolean,
        gap: Int,
        padding: Int,
        paint: (GuiGraphicsExtractor, Int, Int, Int) -> Unit,
        measureChild: (T, Int) -> MinecraftLayout,
    ): MinecraftLayout {
        val available = (width - padding * 2).coerceAtLeast(1)
        // Narrow screens fall back to a column instead of squeezing controls into unusable cells.
        val horizontal = row && children.isNotEmpty() && (available + gap) / children.size - gap >= 42
        val cell = if (horizontal) (available - gap * (children.size - 1)) / children.size else available
        var offset = padding
        var tallest = 0
        val arranged = mutableListOf<Placement>()
        for (child in children) {
            val layout = measureChild(child, cell)
            if (layout.height == 0) continue
            arranged += Placement(layout, if (horizontal) offset else padding, if (horizontal) padding else offset, cell)
            offset += (if (horizontal) cell else layout.height) + gap
            tallest = maxOf(tallest, layout.height)
        }
        val height = if (horizontal) tallest + padding * 2 else (offset - gap).coerceAtLeast(padding) + padding
        return MinecraftLayout(height, { graphics, x, y -> paint(graphics, x, y, height) }, arranged)
    }

    public fun column(vararg parts: MinecraftLayout, gap: Int = theme.spacing): MinecraftLayout {
        var y = 0
        val arranged = parts.filter { it.height > 0 }.map { layout ->
            Placement(layout, 0, y, width).also { y += layout.height + gap }
        }
        return MinecraftLayout((y - gap).coerceAtLeast(0), { _, _, _ -> }, arranged)
    }

    /** Creates a widget once for this node and updates it with the current props on later frames. */
    public fun widget(
        height: Int,
        create: () -> AbstractWidget,
        update: (AbstractWidget) -> Unit = {},
    ): MinecraftLayout = widgetFor(node.identity, height, create, update)

    internal fun widgetFor(
        identity: Any,
        height: Int,
        create: () -> AbstractWidget,
        update: (AbstractWidget) -> Unit,
    ): MinecraftLayout = MinecraftLayout(height, { _, _, _ -> }, emptyList(), Control(identity, create, update))
}
