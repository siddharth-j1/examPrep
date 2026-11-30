package com.examprep.app.ui.reports

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle as DateTextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Chart colors, validated with the dataviz palette script against this app's Material surfaces
 * (light #FEF7FF, dark #141218): the series blue clears 3:1, and each heatmap ramp is one hue,
 * monotone, with its faintest step ≥ 2:1 against the surface. Text never uses these; it stays on
 * the Material text colors (onSurface / onSurfaceVariant).
 */
@Immutable
data class ChartColors(
    val series: Color,
    val grid: Color,
    val axis: Color,
    val heatEmpty: Color,
    /** Four sequential steps, least → most. */
    val heat: List<Color>,
)

@Composable
fun chartColors(): ChartColors = if (isSystemInDarkTheme()) {
    ChartColors(
        series = Color(0xFF338CED), grid = Color(0xFF303030), axis = Color(0xFF474747), heatEmpty = Color(0xFF2A2A2A),
        heat = listOf(Color(0xFF0F4A96), Color(0xFF2370CD), Color(0xFF519CED), Color(0xFF9DC8F7)),
    )
} else {
    ChartColors(
        series = Color(0xFF257DE0), grid = Color(0xFFE7E7E7), axis = Color(0xFFC2C2C2), heatEmpty = Color(0xFFEBE7EE),
        heat = listOf(Color(0xFF6AABF1), Color(0xFF338CED), Color(0xFF1B64BE), Color(0xFF0E3D7E)),
    )
}

// ============================ score per test (line) ============================

/**
 * Score % per test, oldest → newest. Single series: no legend (the card title names it).
 * Tap a point to select it (crosshair + caption shown by the caller). The last point is labeled.
 */
@Composable
fun ScoreTrendChart(
    values: List<Float>,
    xLabels: Pair<String, String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = chartColors()
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val ink = MaterialTheme.colorScheme.onSurface
    val inkMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val tickStyle = MaterialTheme.typography.labelSmall.copy(color = inkMuted)
    val endStyle = MaterialTheme.typography.labelMedium.copy(color = ink)

    // Y range in quarters: 0–100%, extended down if negative marking pushed a score below zero.
    val yMin = minOf(0f, floor((values.minOrNull() ?: 0f) * 4f) / 4f)
    val yMax = 1f
    val description = "Score per test, ${values.size} tests. Last ${pct(values.lastOrNull())}, best ${pct(values.maxOrNull())}."

    Canvas(
        modifier
            .fillMaxWidth()
            .height(190.dp)
            .semantics { contentDescription = description }
            .pointerInput(values) {
                detectTapGestures { tap ->
                    val left = 40.dp.toPx(); val right = size.width - 40.dp.toPx()
                    if (values.isEmpty()) return@detectTapGestures
                    val step = if (values.size == 1) 0f else (right - left) / (values.size - 1)
                    val i = if (values.size == 1) 0 else ((tap.x - left) / step).let { Math.round(it) }.coerceIn(0, values.lastIndex)
                    onSelect(if (i == selected) null else i)
                }
            },
    ) {
        val left = 40.dp.toPx()
        val right = size.width - 40.dp.toPx()
        val top = 10.dp.toPx()
        val bottom = size.height - 22.dp.toPx()
        fun y(v: Float) = bottom - (v - yMin) / (yMax - yMin) * (bottom - top)
        fun x(i: Int) = if (values.size == 1) (left + right) / 2 else left + i * (right - left) / (values.size - 1)

        // Gridlines + y ticks (hairline, solid, recessive).
        var t = yMin
        while (t <= yMax + 1e-4f) {
            val yy = y(t)
            drawLine(if (abs(t) < 1e-4f) colors.axis else colors.grid, Offset(left, yy), Offset(right, yy), strokeWidth = 1.dp.toPx())
            val label = measurer.measure(minus("${Math.round(t * 100)}%"), tickStyle)
            drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), yy - label.size.height / 2))
            t += 0.25f
        }
        // X labels: first and last test.
        val first = measurer.measure(xLabels.first, tickStyle)
        drawText(first, topLeft = Offset(x(0) - if (values.size == 1) first.size.width / 2f else 0f, bottom + 6.dp.toPx()))
        if (values.size > 1) {
            val last = measurer.measure(xLabels.second, tickStyle)
            drawText(last, topLeft = Offset(x(values.lastIndex) - last.size.width, bottom + 6.dp.toPx()))
        }
        if (values.isEmpty()) return@Canvas

        // Crosshair for the selected test.
        selected?.takeIf { it in values.indices }?.let { i ->
            drawLine(colors.axis, Offset(x(i), top), Offset(x(i), bottom), strokeWidth = 1.dp.toPx())
        }
        // 2dp line, round join/cap.
        if (values.size > 1) {
            val path = Path().apply {
                values.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) }
            }
            drawPath(path, colors.series, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Markers: r = 4dp, 2dp surface ring; the selected one is larger.
        values.forEachIndexed { i, v ->
            val r = if (i == selected) 6.dp.toPx() else 4.dp.toPx()
            drawCircle(surface, radius = r + 2.dp.toPx(), center = Offset(x(i), y(v)))
            drawCircle(colors.series, radius = r, center = Offset(x(i), y(v)))
        }
        // Label only the endpoint.
        val end = measurer.measure(pct(values.last()), endStyle)
        drawText(end, topLeft = Offset(x(values.lastIndex) + 8.dp.toPx(), y(values.last()) - end.size.height / 2))
    }
}

private fun pct(v: Float?): String = v?.let { minus("${Math.round(it * 100)}%") } ?: "–"

/** Typographic minus for negative numbers ("−8%", not "-8%"). */
fun minus(text: String): String = text.replace('-', '−')

// ============================ activity heatmap ============================

/** Days are counted from 1970-01-01 (a Thursday) in local time; Monday-first weeks. */
private fun dayOfWeekMon0(day: Long): Int = (((day + 3) % 7 + 7) % 7).toInt()

/**
 * GitHub-style calendar: one column per week (Monday on top), [weeks] weeks ending this week.
 * Counts are binned into four sequential steps by [thresholds] (lower bounds of steps 2–4).
 */
@Composable
fun ActivityHeatmap(
    counts: Map<Long, Int>,
    today: Long,
    thresholds: List<Int>,
    selected: Long?,
    onSelect: (Long?) -> Unit,
    weeks: Int = 18,
    modifier: Modifier = Modifier,
) {
    val colors = chartColors()
    val inkMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    val labelStyle: TextStyle = MaterialTheme.typography.labelSmall.copy(color = inkMuted)
    val firstDay = today - dayOfWeekMon0(today) - (weeks - 1) * 7L

    fun colorFor(n: Int): Color = when {
        n <= 0 -> colors.heatEmpty
        n < thresholds[0] -> colors.heat[0]
        n < thresholds[1] -> colors.heat[1]
        n < thresholds[2] -> colors.heat[2]
        else -> colors.heat[3]
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = 30.dp
        val gap = 2.dp // surface gap between cells
        val cell = minOf((maxWidth - gutter) / weeks - gap, 18.dp)
        val height = 16.dp + (cell + gap) * 7
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = "Activity calendar for the last $weeks weeks. Tap a day for its count." }
                .pointerInput(today, weeks) {
                    detectTapGestures { tap ->
                        val step = (cell + gap).toPx()
                        val col = ((tap.x - gutter.toPx()) / step).toInt()
                        val row = ((tap.y - 16.dp.toPx()) / step).toInt()
                        if (col in 0 until weeks && row in 0..6) {
                            val day = firstDay + col * 7L + row
                            onSelect(if (day > today || day == selected) null else day)
                        } else onSelect(null)
                    }
                },
        ) {
            val step = (cell + gap).toPx()
            val c = cell.toPx()
            val x0 = gutter.toPx()
            val y0 = 16.dp.toPx()
            // Weekday labels (Mon, Wed, Fri).
            listOf(0 to "Mon", 2 to "Wed", 4 to "Fri").forEach { (row, name) ->
                val l = measurer.measure(name, labelStyle)
                drawText(l, topLeft = Offset(0f, y0 + row * step + (c - l.size.height) / 2))
            }
            var lastMonth = -1
            for (col in 0 until weeks) {
                val weekStart = firstDay + col * 7L
                val month = LocalDate.ofEpochDay(weekStart).monthValue
                if (month != lastMonth) {
                    if (col < weeks - 1) {
                        val name = LocalDate.ofEpochDay(weekStart).month.getDisplayName(DateTextStyle.SHORT, Locale.getDefault())
                        drawText(measurer.measure(name, labelStyle), topLeft = Offset(x0 + col * step, 0f))
                    }
                    lastMonth = month
                }
                for (row in 0..6) {
                    val day = weekStart + row
                    if (day > today) continue
                    val topLeft = Offset(x0 + col * step, y0 + row * step)
                    drawRoundRect(colorFor(counts[day] ?: 0), topLeft, Size(c, c), CornerRadius(2.dp.toPx()))
                    if (day == selected) {
                        drawRoundRect(ink, topLeft, Size(c, c), CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
        }
    }
}

@Composable
fun HeatLegend(thresholds: List<Int>, unit: String) {
    val colors = chartColors()
    val swatches = listOf(colors.heatEmpty) + colors.heat
    val ranges = listOf("0", "1–${thresholds[0] - 1}", "${thresholds[0]}–${thresholds[1] - 1}", "${thresholds[1]}–${thresholds[2] - 1}", "${thresholds[2]}+")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Less", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            swatches.forEach { Box(Modifier.size(12.dp).background(it, RoundedCornerShape(2.dp))) }
            Text("More", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            "Steps: ${ranges.drop(1).joinToString(" · ")} $unit a day",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ============================ accuracy by folder (bars) ============================

/**
 * One horizontal bar per folder on a shared 0–100% scale: 10dp thick, 4dp rounded data end,
 * square at the baseline. The value sits beside the name (text colors, never the bar color).
 */
@Composable
fun AccuracyBars(items: List<Triple<String, Float, String>>) {
    val colors = chartColors()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { (name, acc, detail) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row {
                    Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Canvas(
                    Modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = "$name accuracy $detail" },
                ) {
                    // Baseline hairline, then the bar.
                    drawLine(colors.axis, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 1.dp.toPx())
                    val w = size.width * acc.coerceIn(0f, 1f)
                    if (w > 0f) {
                        val r = minOf(4.dp.toPx(), w)
                        val path = Path().apply {
                            addRoundRect(
                                RoundRect(
                                    left = 0f, top = 0f, right = w, bottom = size.height,
                                    topLeftCornerRadius = CornerRadius.Zero, topRightCornerRadius = CornerRadius(r),
                                    bottomRightCornerRadius = CornerRadius(r), bottomLeftCornerRadius = CornerRadius.Zero,
                                ),
                            )
                        }
                        drawPath(path, colors.series)
                    }
                }
            }
        }
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = 4.dp)) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
