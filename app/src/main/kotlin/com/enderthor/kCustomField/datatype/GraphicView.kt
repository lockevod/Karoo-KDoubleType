package com.enderthor.kCustomField.datatype

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import io.hammerhead.karooext.models.UserProfile
import kotlin.math.roundToInt

// ---- Pure layout decisions (JVM-tested in GraphicLayoutTest) ----

private const val SMALL_SLOT_PX = 140
const val COUPLING_RETAINED_COLOR = 0xFF9E9E9E.toInt()

/** Secondaries that can be read while riding: a [pair] of values in a low slot needs all of it; 2 in low or half-width slots. */
fun secondaryCount(widthPx: Int, heightPx: Int, pair: Boolean): Int = when {
    heightPx < SMALL_SLOT_PX -> if (pair) 0 else 2
    widthPx < 300 -> 2
    else -> 3
}

/** Index of the zone holding [value]: the last zone whose min is <= value (0 below the first). */
fun zoneIndexOf(value: Double, zones: List<UserProfile.Zone>): Int? {
    if (zones.isEmpty()) return null
    return zones.indexOfLast { value >= it.min }.coerceAtLeast(0)
}

/** Marker position along the whole bar (0..1): its zone's segment plus the position inside that zone. */
fun markerFraction(value: Double?, zones: List<UserProfile.Zone>): Float? {
    if (value == null) return null
    val i = zoneIndexOf(value, zones) ?: return null
    val z = zones[i]
    val inZone = if (z.max > z.min) ((value - z.min) / (z.max - z.min)).coerceIn(0.0, 1.0) else 0.0
    return ((i + inZone) / zones.size).toFloat()
}

/** Wide and low slot (map page bottom, 1/3 rows): value and zone bar share one row. */
fun isWideLow(w: Float, h: Float): Boolean = w > h * 2.2f

/** W′ battery colour (a resource id): full is green, empty is red — the opposite of training-zone order. */
fun wprimeBatteryColor(pct: Double): Int = when {
    pct >= 80.0 -> com.enderthor.kCustomField.R.color.zone1
    pct >= 55.0 -> com.enderthor.kCustomField.R.color.zone3
    pct >= 30.0 -> com.enderthor.kCustomField.R.color.zone6
    else -> com.enderthor.kCustomField.R.color.zone7
}

/** Zone holding the marker, for highlighting its segment. */
fun currentSegment(marker: Float?, count: Int): Int? =
    if (marker == null || count <= 0) null else (marker * count).toInt().coerceIn(0, count - 1)

/** Coupling value, compact to fit a third of the field: "+3%", "~+3%" while calibrating (estimate), "--" without a value. */
fun couplingText(s: CouplingSnapshot): String {
    val p = s.percent
    if (s.state == DisplayState.NO_VALUE || p == null) return "--"
    val v = "${formatCoupling(p.toDouble())}%"
    return if (s.state == DisplayState.CURRENT_CAL) "~$v" else v
}

/** Coupling band colour (drawn as a tag behind black text), only when personalised; null = plain text. The retained value is plain text too: grey was hard to read. */
fun couplingColor(s: CouplingSnapshot): Int? = couplingBandColor(s)

/** Short strip label for a secondary metric. */
fun secondaryLabel(a: KarooAction): String = when (a) {
    KarooAction.POWER -> "Pwr"
    KarooAction.POWER3s -> "3s"
    KarooAction.POWER5s -> "5s"
    KarooAction.POWER30s -> "30s"
    KarooAction.POWER20m -> "20m"
    KarooAction.AVERAGE_POWER, KarooAction.AVERAGE_HR -> "Avg"
    KarooAction.POWER_LAP -> "Lap"
    KarooAction.POWER_NORMALIZED -> "NP"
    KarooAction.WPRIME_BALANCE -> "W′"
    KarooAction.HRPERCENT -> "%max"
    KarooAction.HR_ZONE -> "Zone"
    KarooAction.AVERAGE_SPEED -> "Avg"
    KarooAction.MAX_SPEED -> "Max"
    KarooAction.SPEED_LAP -> "Lap spd"
    KarooAction.DISTANCE -> "Dist"
    KarooAction.DISTANCE_LAP -> "Lap dist"
    KarooAction.DISTANCE_REMAIN -> "To go"
    KarooAction.TIMETODEST -> "Time left"
    KarooAction.GEAR_RATIO -> "Ratio"
    KarooAction.GEAR_BATTERY -> "Batt"
    else -> a.label
}

/** Secondary value text: "--" when missing, IF and gear ratio with 2 decimals, speed, distance and grade with 1, the rest as an integer. */
fun secondaryText(a: KarooAction, value: Double?): String = when {
    value == null -> "--"
    a == KarooAction.IF || a == KarooAction.GEAR_RATIO -> String.format(java.util.Locale.US, "%.2f", value)
    a == KarooAction.TIMETODEST -> formatTimeRemaining(value).let { if (':' in it) it.removePrefix("0") else "${it}m" }
    a == KarooAction.SLOPE || a.convert == "speed" || a.convert == "distance" -> oneDecimal(a, value)
    else -> value.roundToInt().toString()
}

// ---- Rendered state (equal frames are not sent) ----

data class GraphicCell(val label: String, val text: String, val color: Int?)

/** What goes beside or under a main value. */
sealed interface Gauge
data class ZoneGauge(val segments: List<Int>, val marker: Float?, val label: String?) : Gauge
data class WPrimeGauge(val percent: Int?, val color: Int) : Gauge
/** Difference with the average: green above, orange below, grey unknown. */
data class DeltaGauge(val text: String, val up: Boolean?) : Gauge
data class ProgressGauge(val fraction: Float, val text: String) : Gauge
data class GearsGauge(val front: Gear?, val rear: Gear?) : Gauge

data class GraphicMain(val text: String, val unit: String, val gauges: List<Gauge>)

/** One main value, or two side by side; secondaries below. */
data class GraphicFrame(val mains: List<GraphicMain>, val cells: List<GraphicCell>)

/** The whole graphic field: value beside (wide slots) or over its gauges; secondaries below. */
internal class GraphicRenderer : FieldPainter() {

    fun render(f: GraphicFrame, slotW: Int, slotH: Int): FieldBitmaps {
        val scale = bitmapScale(slotW, slotH)
        val bw = (slotW * scale).toInt()
        val bh = (slotH * scale).toInt()
        val left = (radarPx(slotW) * scale).toFloat()
        val w = bw - left
        val h = bh.toFloat()
        return paint(bw, bh) { c, ink ->
            c.translate(left, 0f)
            ink.translate(left, 0f)
            val cellsH = if (f.cells.isEmpty()) 0f else h * 0.35f
            val top = h - cellsH
            if (f.mains.size == 1) {
                if (isWideLow(bw.toFloat(), h)) drawBeside(c, ink, f.mains[0], w, top) else drawStacked(c, ink, f.mains[0], 0f, w, top)
            } else {
                val half = w / f.mains.size
                // Half a half-width slot: a unit would be 0.5 mm tall, its room goes to the digits.
                val mains = if (half < 150f) f.mains.map { it.copy(unit = "") } else f.mains
                // Same size for all the values, or the pair looks uneven.
                val size = mains.minOf { stackedSize(it, half, top) }
                mains.forEachIndexed { i, m ->
                    drawStacked(c, ink, m, half * i, half, top, size)
                    if (i > 0) divider(ink, half * i, 0f, top)
                }
            }
            if (cellsH > 0f) drawCells(c, ink, f.cells, w, top, cellsH)
        }
    }

    // The usual widest text counted, so 99 -> 100 or 9 -> 10 does not change the size.
    private fun mainEm(m: GraphicMain): Float {
        val least = when { '.' in m.text -> "00.0"; '×' in m.text -> "00×00"; 'F' in m.text -> "F0\u00A0R00"; else -> "000" }
        return listOf(m.text, least).maxOf { value(null, "$it ${m.unit}".trim(), 0f, 0f, 100f, unitScale = UNIT) } / 100f
    }

    private fun drawBeside(c: Canvas, ink: Canvas, m: GraphicMain, w: Float, top: Float) {
        val pad = w * 0.015f
        val em = mainEm(m)
        val share = when (m.gauges.firstOrNull()) { null -> 0.97f; is DeltaGauge -> 0.62f; else -> 0.54f }
        val size = minOf(top * 1.22f, w * share / em)
        value(ink, "${m.text} ${m.unit}".trim(), pad, top / 2f, size, unitScale = UNIT)
        val x = pad + em * size + w * 0.025f
        val colW = w - x - pad
        if (m.gauges.size > 1) {
            gauge(c, ink, m.gauges[0], x, top * 0.05f, colW, top * 0.45f)
            gauge(c, ink, m.gauges[1], x, top * 0.57f, colW, top * 0.36f)
        } else when (val g = m.gauges.firstOrNull()) {
            null -> {}
            is ZoneGauge -> gauge(c, ink, g, x, top * 0.18f, colW, top * 0.58f)
            is DeltaGauge -> {
                val label = "VS AVG"
                // In a low slot the label would be 1 mm tall: all for the number.
                if (top < 80f) return delta(c, ink, g, x, top * 0.1f, colW, top * 0.8f)
                val labelSize = minOf(top * 0.26f, colW * 0.9f / em(label))
                write(ink, label, x + (colW - em(label) * labelSize) / 2f, top * 0.16f, labelSize)
                delta(c, ink, g, x, top * 0.33f, colW, top * 0.55f)
            }
            is GearsGauge -> gauge(c, ink, g, x, top * 0.06f, colW, top * 0.88f)
            else -> gauge(c, ink, g, x, top * 0.27f, colW, top * 0.46f)
        }
    }

    /** Height of a gauge under the value, of the space over the secondaries. */
    private fun gaugeShare(m: GraphicMain, g: Gauge): Float = when (g) {
        is WPrimeGauge -> 0.24f
        is GearsGauge -> 0.36f
        else -> if (m.gauges.size > 1) 0.28f else 0.33f
    }

    private fun gaugesHeight(m: GraphicMain, top: Float): Float = m.gauges.sumOf { gaugeShare(m, it).toDouble() }.toFloat() * top

    private fun stackedSize(m: GraphicMain, w: Float, top: Float): Float =
        minOf((top - gaugesHeight(m, top) - top * 0.06f) * 1.25f, w * (if (m.unit.isEmpty()) 0.88f else 0.95f) / mainEm(m))

    private fun drawStacked(c: Canvas, ink: Canvas, m: GraphicMain, left: Float, w: Float, top: Float, size: Float = stackedSize(m, w, top)) {
        val pad = w * 0.03f
        val gap = top * 0.03f
        val valueH = top - gaugesHeight(m, top) - gap * 2
        val s = "${m.text} ${m.unit}".trim()
        value(ink, s, left + (w - value(null, s, 0f, 0f, size, unitScale = UNIT)) / 2f, valueH / 2f, size, unitScale = UNIT)
        var y = valueH + gap * 0.5f
        m.gauges.forEach { g ->
            val h = gaugeShare(m, g) * top
            gauge(c, ink, g, left + pad, y, w - 2 * pad, h)
            y += h + gap
        }
    }

    private fun gauge(c: Canvas, ink: Canvas, g: Gauge, x: Float, top: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        when (g) {
            is ZoneGauge -> zoneBar(c, ink, g.segments, g.marker, g.label, x, top, w, h)
            is WPrimeGauge -> {
                bar(c, ink, (g.percent ?: 0) / 100f, g.color, x, top, w, h)
                val pct = g.percent?.let { "$it%" } ?: "--"
                val size = minOf(h * 1.05f, w * 0.88f / (em("W′") * 0.75f + 0.25f + em("100%")))
                // Each side of the fill's edge in its own text colour: black on the red of an empty W′ is hard to read.
                val edge = x + w * ((g.percent ?: 0) / 100f).coerceIn(0f, 1f)
                for ((from, to, color) in listOf(Triple(x, edge, onColor(g.color)), Triple(edge, x + w, Color.BLACK))) {
                    c.save()
                    c.clipRect(from, top, to, top + h)
                    write(c, "W′", x + w * 0.05f, top + h / 2f, size * 0.75f, color)
                    write(c, pct, x + w * 0.95f - em(pct) * size, top + h / 2f, size, color)
                    c.restore()
                }
            }
            is DeltaGauge -> delta(c, ink, g, x, top, w, h)
            is ProgressGauge -> {
                bar(c, ink, g.fraction, PROGRESS, x, top, w, h)
                val size = minOf(h * 1.05f, w * 0.9f / em(g.text))
                write(c, g.text, x + (w - em(g.text) * size) / 2f, top + h / 2f, size)
            }
            is GearsGauge -> gears(c, ink, g, x, top, w, h)
        }
    }

    /** Filled bar on a track that is light in both themes, so black text on it always reads. */
    private fun bar(c: Canvas, ink: Canvas, fraction: Float, color: Int, x: Float, top: Float, w: Float, h: Float) {
        val r = h * 0.22f
        path.rewind()
        path.addRoundRect(x, top, x + w, top + h, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(path)
        c.drawColor(TRACK)
        fill.color = color
        c.drawRect(x, top, x + w * fraction.coerceIn(0f, 1f), top + h, fill)
        c.restore()
        outline(ink, x, top, x + w, top + h, r)
    }

    /** Tag with an arrow: the direction reads without relying on the colour. */
    private fun delta(c: Canvas, ink: Canvas, g: DeltaGauge, x: Float, top: Float, w: Float, h: Float) {
        val s = g.text
        bar(c, ink, 1f, when (g.up) { null -> TRACK; true -> UP; false -> DOWN }, x, top, w, h)
        val arrow = if (g.up == null) 0f else 0.75f
        val size = minOf(h * 1.05f, w * 0.88f / (em(s) + arrow))
        val left = x + (w - (em(s) + arrow) * size) / 2f
        val mid = top + h / 2f
        if (g.up != null) {
            val a = size * 0.27f
            val tip = if (g.up) -a else a
            path.rewind()
            path.moveTo(left, mid - tip); path.lineTo(left + 2 * a, mid - tip); path.lineTo(left + a, mid + tip); path.close()
            fill.color = Color.BLACK
            c.drawPath(path, fill)
        }
        write(c, s, left + arrow * size, mid, size)
    }

    /**
     * Chainrings (small to large) and sprockets (large to small) seen from above. The engaged ones are
     * full height and in the text colour: thin plates told apart only by colour are lost in the sun.
     */
    private fun gears(c: Canvas, ink: Canvas, g: GearsGauge, x: Float, top: Float, w: Float, h: Float) {
        val front = g.front?.count ?: 0
        val rear = g.rear?.count ?: 0
        val gapEm = if (front > 0 && rear > 0) 1f else 0f
        if (front + rear == 0) return
        // Chainrings 1.4 times as wide as sprockets.
        val unit = minOf(w / (front * 1.4f + gapEm + rear), h * 0.35f)
        var left = x + (w - unit * (front * 1.4f + gapEm + rear)) / 2f
        fun plate(on: Boolean, width: Float, height: Float) {
            fill.color = if (on) Color.BLACK else IDLE_PLATE
            val r = width * 0.2f
            val ph = if (on) h else height
            (if (on) ink else c).drawRoundRect(left, top + (h - ph) / 2f, left + width * 0.78f, top + (h + ph) / 2f, r, r, fill)
            left += width
        }
        for (i in 1..front) plate(i == g.front?.position, unit * 1.4f, h * (0.85f - 0.25f * (front - i) / maxOf(1, front - 1)))
        left += gapEm * unit
        for (i in 1..rear) plate(i == g.rear?.position, unit, h * (0.85f - 0.5f * (i - 1) / maxOf(1, rear - 1)))
    }

    /** Label over value; beside it in low slots, where a label row would be too small to read. */
    private fun drawCells(c: Canvas, ink: Canvas, cells: List<GraphicCell>, w: Float, top: Float, h: Float) {
        val cellW = w / cells.size
        val room = cellW * 0.93f
        val beside = cells.size < 3 && h < 50f
        val labelScale = 0.5f
        val valueEm = maxOf(cells.maxOf { em(it.text) + if (it.color != null) 0.24f else 0f }, em("000"))
        val size = if (beside) minOf(h, room / (valueEm + 0.2f + cells.maxOf { em(it.label.uppercase()) } * labelScale))
            else minOf(h * 0.74f, room / valueEm)
        cells.forEachIndexed { i, cell ->
            val left = cellW * i
            val label = cell.label.uppercase()
            val tagPad = if (cell.color != null) size * 0.12f else 0f
            val textW = em(cell.text) * size
            // Clear of the lower edge: the next field starts there.
            val mid = top + h * (if (beside) 0.46f else 0.635f)
            val x: Float
            if (beside) {
                val labelW = em(label) * size * labelScale
                val start = left + (cellW - labelW - size * 0.2f - textW - 2 * tagPad) / 2f
                write(ink, label, start, mid, size * labelScale)
                x = start + labelW + size * 0.2f + tagPad
            } else {
                val labelSize = minOf(h * 0.34f, room / em(label))
                write(ink, label, left + (cellW - em(label) * labelSize) / 2f, top + h * 0.15f, labelSize)
                x = left + (cellW - textW) / 2f
            }
            if (cell.color != null) {
                // Band colour as a tag: pale colours as text did not read on white.
                val half = size * 0.38f
                fill.color = cell.color
                c.drawRoundRect(x - tagPad, mid - half, x + textW + tagPad, mid + half, half * 0.3f, half * 0.3f, fill)
            }
            write(if (cell.color != null) c else ink, cell.text, x, mid, size, cell.color?.let(::onColor) ?: Color.BLACK)
            if (i > 0) divider(ink, left, top, h)
        }
    }

    private companion object {
        const val UNIT = 0.2f
        const val TRACK = 0xFFCFCFCF.toInt()
        const val IDLE_PLATE = 0xFF8A8A8A.toInt()
        const val UP = 0xFF1FD98A.toInt()
        const val DOWN = 0xFFF9743F.toInt()
        const val PROGRESS = 0xFF3DB8D6.toInt()
    }
}
