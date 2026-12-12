package com.openui.minecraft.fabric

import com.openui.lang.OpenUIValue
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private val chartColors = intArrayOf(
    0xff94caff.toInt(), 0xffa6dc86.toInt(), 0xffffd182.toInt(), 0xffd3a9ff.toInt(),
    0xff70d7c6.toInt(), 0xffffa19b.toInt(),
)

private fun chartColor(index: Int): Int = chartColors[index % chartColors.size]

private fun OpenUIValue.number(): Double? = numberOrNull()?.takeIf(Double::isFinite)

private fun MinecraftRenderContext.labels(): List<String> = prop("labels").items().map { it.stringOrNull().orEmpty() }

private data class ChartSeries(val label: String, val values: List<Double?>)

internal fun barChart(context: MinecraftRenderContext): MinecraftLayout = cartesianChart(context, bars = true)

internal fun lineChart(context: MinecraftRenderContext): MinecraftLayout = cartesianChart(context, bars = false)

private fun cartesianChart(context: MinecraftRenderContext, bars: Boolean): MinecraftLayout = with(context) {
    val labels = labels()
    val series = children("series").map { child ->
        val props = child.element.props
        ChartSeries(props["category"]?.stringOrNull().orEmpty(), props["values"].items().map { it.number() })
    }
    if (labels.isEmpty() || series.isEmpty()) return text("No chart data", theme.muted)
    val variant = string("variant")
    val stacked = bars && variant == "stacked"
    // Normalize before adding stacks, so even very large finite values fit in the same plot.
    val scale = series.maxOf { line -> line.values.maxOfOrNull { kotlin.math.abs(it ?: 0.0) } ?: 0.0 }
        .takeIf { it > 0.0 } ?: 1.0
    val values = labels.indices.map { index -> series.map { it.values.getOrNull(index)?.div(scale) } }
    fun extent(category: List<Double?>, positive: Boolean): Double {
        val side = category.mapNotNull { it?.takeIf { value -> if (positive) value > 0 else value < 0 } }
        return if (stacked) side.sum()
            else if (positive) side.maxOrNull() ?: 0.0 else side.minOrNull() ?: 0.0
    }
    val minimum = values.minOf { extent(it, positive = false) }
    val maximum = values.maxOf { extent(it, positive = true) }.let { if (it == minimum) 1.0 else it }
    val plotHeight = prop("height")?.numberOrNull()?.toInt()?.coerceIn(36, 196) ?: 80
    val axisWidth = minOf(42, width / 4)
    val plotWidth = (width - axisWidth - 2).coerceAtLeast(1)
    val cell = plotWidth.toDouble() / labels.size
    fun x(index: Int): Int = axisWidth + ((index + 0.5) * cell).toInt()
    fun y(value: Double): Int = ((maximum - value) / (maximum - minimum) * (plotHeight - 1)).roundToInt()
    fun tick(value: Double): String {
        val actual = value * scale
        return if (actual.isFinite()) OpenUIValue.of(actual).toString() else if (actual < 0) "−∞" else "∞"
    }
    val topTick = fit(tick(maximum), axisWidth - 2)
    val bottomTick = fit(tick(minimum), axisWidth - 2)
    val labelStride = (36 / cell).toInt().coerceAtLeast(1)
    val captions = labels.map { fit(it, (cell * labelStride).toInt().coerceIn(1, plotWidth)) }

    val plot = MinecraftLayout(plotHeight + font.lineHeight + 4) { graphics, left, top ->
        graphics.fill(left + axisWidth, top, left + axisWidth + plotWidth, top + plotHeight, theme.inset)
        graphics.horizontalLine(left + axisWidth, left + axisWidth + plotWidth - 1, top + y(0.0), theme.border)
        graphics.text(font, topTick, left, top, theme.muted, false)
        graphics.text(font, bottomTick, left, top + plotHeight - font.lineHeight, theme.muted, false)
        if (bars) {
            val span = cell * 0.76 / if (stacked) 1 else series.size
            values.forEachIndexed { index, category ->
                var positive = 0.0
                var negative = 0.0
                category.forEachIndexed seriesLoop@{ seriesIndex, value ->
                    if (value == null || value == 0.0) return@seriesLoop
                    val base = if (!stacked) 0.0 else if (value > 0) positive else negative
                    val end = base + value
                    if (value > 0) positive = end else negative = end
                    val startX = left + x(index) - (cell * 0.38).toInt() +
                        (if (stacked) 0 else (seriesIndex * span).toInt())
                    val lowY = top + minOf(y(base), y(end))
                    val highY = top + maxOf(y(base), y(end))
                    graphics.fill(startX, lowY, startX + (span.toInt() - 1).coerceAtLeast(1),
                        maxOf(lowY + 1, highY), chartColor(seriesIndex))
                }
            }
        } else {
            series.indices.forEach { seriesIndex ->
                val color = chartColor(seriesIndex)
                var previous: Pair<Int, Int>? = null
                values.forEachIndexed pointLoop@{ index, category ->
                    val value = category[seriesIndex]
                    if (value == null) {
                        previous = null
                        return@pointLoop
                    }
                    val px = left + x(index)
                    val py = top + y(value)
                    previous?.let { (fromX, fromY) -> chartLine(graphics, fromX, fromY, px, py, color, variant) }
                    graphics.fill(px - 1, py - 1, px + 2, py + 2, color)
                    previous = px to py
                }
            }
        }
        for (index in labels.indices step labelStride) {
            val caption = captions[index]
            val start = (left + x(index) - font.width(caption) / 2)
                .coerceIn(left + axisWidth, left + axisWidth + plotWidth - font.width(caption))
            graphics.text(font, caption, start, top + plotHeight + 3, theme.muted, false)
        }
    }
    column(text(string("yLabel"), theme.muted), plot, text(string("xLabel"), theme.muted),
        legend(series.map { it.label }), gap = 3)
}

private fun chartLine(
    graphics: GuiGraphicsExtractor, x1: Int, y1: Int, x2: Int, y2: Int, color: Int, variant: String,
) {
    fun segment(fromX: Int, fromY: Int, toX: Int, toY: Int) {
        val dx = (toX - fromX).toDouble()
        val dy = (toY - fromY).toDouble()
        val length = hypot(dx, dy).roundToInt()
        if (length == 0) return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(fromX.toFloat(), fromY.toFloat())
            pose.rotate(atan2(dy, dx).toFloat())
            graphics.fill(0, 0, length, 1, color)
        } finally {
            pose.popMatrix()
        }
    }
    if (variant == "step") {
        val middle = (x1 + x2) / 2
        segment(x1, y1, middle, y1)
        segment(middle, y1, middle, y2)
        segment(middle, y2, x2, y2)
    } else {
        segment(x1, y1, x2, y2)
    }
}

private fun MinecraftRenderContext.legend(labels: List<String>): MinecraftLayout =
    column(*labels.mapIndexed { index, label -> text(label, chartColor(index)) }.toTypedArray(), gap = 1)

internal fun pieChart(context: MinecraftRenderContext): MinecraftLayout = with(context) {
    val labels = labels()
    if (labels.isEmpty()) return text("No chart data", theme.muted)
    val input = prop("values").items()
    val values = labels.indices.map { input.getOrNull(it)?.number()?.coerceAtLeast(0.0) ?: 0.0 }
    val scale = values.max().takeIf { it > 0 } ?: 1.0
    val fractions = values.map { it / scale }
    val total = fractions.sum()
    val semicircle = string("appearance") == "semiCircular"
    val radius = minOf(41, (width - 1) / 2)
    val hole = if (string("variant") == "donut") radius / 2 else 0
    val height = if (semicircle) radius else radius * 2
    val arc = if (semicircle) PI else 2 * PI
    val ends = fractions.runningFold(0.0, Double::plus).drop(1)
    data class Band(val left: Int, val right: Int, val row: Int, val color: Int)
    val bands = buildList {
        for (row in 0 until height) {
            val dy = row - radius + 0.5
            fun color(column: Int): Int {
                val dx = column - radius + 0.5
                val distance = dx * dx + dy * dy
                if (distance > radius * radius || distance < hole * hole) return 0
                if (total == 0.0) return theme.border
                val angle = if (semicircle) atan2(-dy, -dx) else (atan2(dx, -dy) + arc) % arc
                val progress = angle / arc * total
                val slice = -ends.binarySearch { end -> if (end <= progress) -1 else 1 } - 1
                return chartColor(slice.coerceAtMost(labels.lastIndex))
            }
            var start = 0
            var active = color(0)
            for (column in 1..radius * 2) {
                val next = if (column == radius * 2) 0 else color(column)
                if (next == active) continue
                if (active != 0) add(Band(start, column, row, active))
                start = column
                active = next
            }
        }
    }
    val disk = MinecraftLayout(height) { graphics, x, y ->
        val left = x + width / 2 - radius
        bands.forEach { band ->
            graphics.fill(left + band.left, y + band.row, left + band.right, y + band.row + 1, band.color)
        }
    }
    column(disk, legend(labels.mapIndexed { index, label -> "$label  ${OpenUIValue.of(values[index])}" }))
}
