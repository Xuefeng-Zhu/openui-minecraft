package com.openui.minecraft.fabric

import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.RenderNode

internal fun registerDefaults(registry: MinecraftRendererRegistry): MinecraftRendererRegistry = registry.apply {
    register("Stack", ::stack)
    register("Tabs", ::tabs)
    register("Card", ::card)
    register("CardHeader") { it.heading("title", "subtitle") }
    register("InlineHeader") { it.heading("heading", "description") }
    register("Label") { it.text(it.string("text"), bold = true) }
    register("TextContent", ::textContent)
    register("Text") { it.heading("value", "subtext", it.string("size") == "lg") }
    register("BoldText") { it.heading("value", "subtext") }
    register("Separator", ::separator)
    register("Callout", ::callout)
    register("TextCallout", ::callout)
    register("Tag", ::tag)
    register("TagBlock", ::tagBlock)
    register("ImageGallery", ::imageGallery)
    register("Slider", ::slider)
    register("Button") { it.actionButton(it.string("label")) }
    register("Buttons") { it.flow(it.children("buttons"), it.string("direction") != "column", it.theme.spacing) }
    register("Input", ::textField)
    register("TextArea", ::textField)
    register("Select", ::select)
    register("CheckBoxGroup", ::toggleGroup)
    register("SwitchGroup", ::toggleGroup)
    register("FormControl", ::formControl)
    register("Form", ::form)
    register("Table", ::table)
    register("Col") { it.text(it.string("label"), bold = true) }
    register("BarChart", ::barChart)
    register("LineChart", ::lineChart)
    register("PieChart", ::pieChart)
    register("ListBlock", ::listBlock)
    register("ListItem", ::listItem)
    register("ProgressBar", ::progressBar)
}

private fun MinecraftRenderContext.gap(): Int = when (string("gap")) {
    "none" -> 0
    "xs" -> theme.spacing / 3
    "s" -> theme.spacing * 2 / 3
    "l" -> theme.spacing * 2
    "xl" -> theme.spacing * 3
    "2xl" -> theme.spacing * 4
    else -> theme.spacing
}

private fun stack(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    stackFlow(stackChildren(node), string("direction") == "row", gap())
}

internal sealed interface StackChild {
    data class Component(val node: RenderNode) : StackChild
    data class Text(val value: String) : StackChild
}

internal fun stackChildren(node: RenderNode): List<StackChild> {
    val bySlot = node.children.associateBy(RenderNode::slot)
    return buildList {
        fun collect(value: OpenUIValue, path: List<String>) {
            when {
                value is OpenUIElement -> bySlot[path]?.let { add(StackChild.Component(it)) }
                value is OpenUIArray -> value.items.forEachIndexed { index, item -> collect(item, path + index.toString()) }
                value.stringOrNull() != null || value.numberOrNull() != null || value.boolOrNull() != null ->
                    add(StackChild.Text(value.display()))
            }
        }
        node.element.props["children"]?.let { collect(it, listOf("children")) }
    }
}

private fun card(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val variant = string("variant")
    val background = if (variant == "sunk") theme.inset else theme.panel
    flow(children("children"), string("direction") == "row", gap(), if (variant == "clear") 0 else theme.padding) {
        graphics, x, y, height ->
        if (variant != "clear") {
            graphics.fill(x, y, x + width, y + height, background)
            graphics.fill(x, y, x + width, y + 1, theme.border)
        }
    }
}

private fun MinecraftRenderContext.heading(title: String, subtitle: String, large: Boolean = true): MinecraftLayout =
    column(text(string(title), scale = if (large) 1.25f else 1f, bold = large),
        text(string(subtitle), theme.muted), gap = 2)

private fun textContent(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val size = string("size")
    val scale = when {
        size.startsWith("small") -> 0.9f
        size.startsWith("large") -> 1.25f
        else -> 1f
    }
    text(string("text"), scale = scale, bold = size.endsWith("-heavy"))
}

private fun separator(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val vertical = string("orientation") == "vertical"
    MinecraftLayout(if (vertical) theme.controlHeight else 3) { graphics, x, y ->
        if (vertical) graphics.fill(x + width / 2, y, x + width / 2 + 1, y + theme.controlHeight, theme.border)
        else graphics.fill(x, y + 1, x + width, y + 2, theme.border)
    }
}

private fun callout(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    if (value("visible")?.boolOrNull() == false) return MinecraftLayout(0)
    val accent = theme.accent(string("variant"))
    val padding = theme.padding
    val inner = (width - padding * 2).coerceAtLeast(1)
    val content = column(
        text(string("title"), accent, bold = true, width = inner),
        text(string("description"), theme.text, width = inner),
        gap = 2,
    )
    val height = content.height + padding * 2
    MinecraftLayout(height, { graphics, x, y ->
        graphics.fill(x, y, x + width, y + height, theme.panel)
        graphics.fill(x, y, x + 2, y + height, accent)
    }, listOf(Placement(content, padding, padding, inner)))
}

private data class TagLabel(val label: String, val width: Int)

private fun MinecraftRenderContext.tags(labels: List<String>, size: String, color: Int): MinecraftLayout {
    val padding = when (size) {
        "sm" -> 3
        "lg" -> 6
        else -> 4
    }
    val height = font.lineHeight + padding * 2
    val chips = mutableListOf<Placement>()
    var x = 0
    var y = 0
    for (raw in labels.filter(String::isNotEmpty)) {
        val label = TagLabel(fit(raw, width - padding * 2), (font.width(raw) + padding * 2).coerceAtMost(width))
        if (x > 0 && x + label.width > width) {
            x = 0
            y += height + theme.spacing
        }
        val chip = MinecraftLayout(height) { graphics, left, top ->
            graphics.fill(left, top, left + label.width, top + height, theme.inset)
            graphics.fill(left, top + height - 1, left + label.width, top + height, color)
            graphics.text(font, label.label, left + padding, top + padding, color, false)
        }
        chips += Placement(chip, x, y, label.width)
        x += label.width + theme.spacing
    }
    return MinecraftLayout(if (chips.isEmpty()) 0 else y + height, { _, _, _ -> }, chips)
}

private fun tag(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    tags(listOf(string("text")), string("size"), theme.accent(string("variant")))
}

private fun tagBlock(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    tags(prop("tags").items().mapNotNull { it.stringOrNull() }, string("size"), theme.info)
}

private fun form(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val content = children("fields") + children("children")
    flow(content + children("buttons"), false, theme.spacing)
}

private fun formControl(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val input = children("input").firstOrNull()
    val error = input?.let { frame.fieldErrors[it.identity] }.orEmpty()
    val help = if (error.isEmpty()) text(string("hint"), theme.muted) else text(error, theme.error)
    column(text(string("label"), bold = true), input?.let { measure(it) } ?: MinecraftLayout(0),
        help, gap = 3)
}

private fun listBlock(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    // Measurements stay delegated to each ListItem so its optional action keeps its own identity.
    val numbered = string("variant") == "number"
    val inset = if (numbered) font.width("${children("items").size}. ") else 0
    var y = 0
    val items = children("items").mapIndexed { index, item ->
        val layout = measure(item, width - inset)
        val placed = Placement(layout, inset, y, width - inset)
        y += layout.height + theme.spacing
        val prefix = if (numbered) "${index + 1}." else ""
        placed to prefix
    }
    MinecraftLayout((y - theme.spacing).coerceAtLeast(0), { graphics, x, top ->
        items.forEach { (item, prefix) -> graphics.text(font, prefix, x, top + item.y, theme.muted, false) }
    }, items.map { it.first })
}

private fun listItem(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val label = string("actionLabel")
    column(heading("title", "subtitle", large = false),
        if (label.isEmpty()) MinecraftLayout(0) else actionButton(label), gap = 3)
}

/** One cell per data item. Element items keep their node so they render as components. */
internal fun tableCells(column: RenderNode): List<StackChild> {
    val bySlot = column.children.associateBy(RenderNode::slot)
    return column.element.props["data"].items().mapIndexed { index, item ->
        val node = if (item is OpenUIElement) bySlot[listOf("data", index.toString())] else null
        if (node != null) StackChild.Component(node) else StackChild.Text(item.display())
    }
}

private fun table(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val columns = children("columns")
    if (columns.isEmpty()) return MinecraftLayout(0)
    val labels = columns.map { it.element.props["label"]?.stringOrNull().orEmpty() }
    val data = columns.map(::tableCells)
    val rows = data.maxOf { it.size }
    val pad = theme.spacing / 2
    val textRow = font.lineHeight + theme.spacing
    val numeric = columns.map { it.element.props["type"]?.stringOrNull() == "number" }
    fun left(column: Int) = width * column / columns.size
    fun right(column: Int) = width * (column + 1) / columns.size
    // Element cells are measured at their column width, so rows grow to fit their tallest cell.
    val placed = mutableListOf<Placement>()
    val tops = IntArray(rows + 2)
    tops[1] = textRow
    for (row in 1..rows) {
        var height = textRow
        data.forEachIndexed { column, cells ->
            val node = (cells.getOrNull(row - 1) as? StackChild.Component)?.node ?: return@forEachIndexed
            val cellWidth = (right(column) - left(column) - pad * 2).coerceAtLeast(1)
            val layout = measure(node, cellWidth)
            placed += Placement(layout, left(column) + pad, tops[row] + pad, cellWidth)
            height = maxOf(height, layout.height + pad * 2)
        }
        tops[row + 1] = tops[row] + height
    }
    MinecraftLayout(tops[rows + 1], { graphics, x, y ->
        // Use the screen's scroll clip to visit only rows inside the viewport.
        val clip = graphics.guiHeight()
        val first = (tops.binarySearch(-y).let { if (it >= 0) it else -it - 2 }).coerceIn(0, rows)
        for (row in first..rows) {
            val top = y + tops[row]
            if (top >= clip) break
            val background = when {
                row == 0 -> theme.border
                row % 2 == 1 -> theme.inset
                else -> theme.panel
            }
            graphics.fill(x, top, x + width, y + tops[row + 1], background)
            labels.forEachIndexed { column, label ->
                val contents = if (row == 0) label else (data[column].getOrNull(row - 1) as? StackChild.Text)?.value ?: return@forEachIndexed
                val cell = fit(contents, right(column) - left(column) - pad * 2)
                val start = if (numeric[column]) x + right(column) - pad - font.width(cell) else x + left(column) + pad
                graphics.text(font, cell, start, top + pad, theme.text, false)
            }
        }
    }, placed)
}

private fun progressBar(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val max = prop("max")?.numberOrNull()?.takeIf { it > 0 } ?: 100.0
    val fraction = ((prop("value")?.numberOrNull() ?: 0.0) / max).coerceIn(0.0, 1.0)
    val caption = string("label").ifEmpty { "${(fraction * 100).toInt()}%" }
    column(text(caption, theme.muted), MinecraftLayout(theme.spacing) { graphics, x, y ->
        graphics.fill(x, y, x + width, y + theme.spacing, theme.inset)
        graphics.fill(x, y, x + (width * fraction).toInt(), y + theme.spacing, theme.success)
    }, gap = 3)
}

internal fun MinecraftRenderContext.fit(value: String, width: Int): String = when {
    width < 1 -> ""
    font.width(value) <= width -> value
    width < font.width("…") -> font.plainSubstrByWidth(value, width)
    else -> font.plainSubstrByWidth(value, width - font.width("…")) + "…"
}

internal fun OpenUIValue?.items(): List<OpenUIValue> = (this as? OpenUIArray)?.items.orEmpty()

private fun OpenUIValue?.display(): String = when {
    this == null || isNull -> ""
    else -> stringOrNull() ?: toString()
}
