package com.enderthor.kCustomField.datatype

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.Zone
import com.enderthor.kCustomField.extensions.getZone
import com.enderthor.kCustomField.extensions.graphicZoneColor
import com.enderthor.kCustomField.extensions.slopeZones
import kotlin.math.abs
import kotlin.math.roundToInt

/** A metric under the graph; [color] = its zone, null when it has none. */
internal data class StripCell(val icon: Int, val text: String, val color: Int?)

/** What a frame shows around the graph. Stats and grade as "number unit". */
internal data class ProfileTexts(
    val grade: String, val gradeColor: Int?, val stats: List<String>, val strip: List<StripCell>, val message: String?,
)

/** Draws the whole climb profile field: header, graph and metric strip. */
internal class ClimbProfileRenderer : FieldPainter() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val icons = HashMap<Int, Drawable?>()
    private val zoneColors = IntArray(Zone.entries.size)

    fun render(
        context: Context, layout: ClimbLayout, window: ProfileWindow?, nextStartM: Double?, texts: ProfileTexts,
        markerDimmed: Boolean, blockMeters: Int, zwift: Boolean,
    ): FieldBitmaps {
        val w = layout.width.toFloat()
        val h = layout.height.toFloat()
        for (z in Zone.entries) zoneColors[z.ordinal] =
            if (zwift) ContextCompat.getColor(context, z.colorZwift) else graphicZoneColor(context, z)

        val top = layout.headerH.toFloat()
        val graphH = h - top - layout.stripH
        return paint(layout.width, layout.height) { color, ink ->
            drawHeader(color, ink, texts, layout.radarW.toFloat(), w, top)
            for (c in listOf(color, ink)) { c.save(); c.translate(0f, top); c.clipRect(0f, 0f, w, graphH) }
            if (texts.message != null) {
                val em = em(texts.message)
                val size = minOf(graphH * 0.45f, w * 0.92f / em)
                write(ink, texts.message, (w - em * size) / 2f, graphH / 2f, size)
            } else if (window != null && window.toM > window.fromM && window.blocks.isNotEmpty() && graphH > 0f) {
                drawGraph(color, ink, window, nextStartM, markerDimmed, blockMeters, ContextCompat.getColor(context, R.color.zone7), w, graphH)
            }
            color.restore(); ink.restore()
            if (layout.stripH > 0) drawStrip(context, color, ink, texts.strip, w, h - layout.stripH, layout.stripH.toFloat())
        }
    }

    /** From [left]: grade on its colour, then distance and climbing left, all at the largest size that fits the row. */
    private fun drawHeader(color: Canvas, ink: Canvas, t: ProfileTexts, left: Float, w: Float, h: Float) {
        if (h <= 0f) return
        val items = listOf(t.grade) + t.stats
        val mid = h / 2f
        // Widths in ems. The grade counts as at least "10.0 %" so the size does not jump around 10 %.
        val ems = items.mapIndexed { i, s -> maxOf(value(null, s, 0f, 0f, 100f), if (i == 0) value(null, "10.0 %", 0f, 0f, 100f) else 0f) / 100f }
        val size = minOf(h * 0.98f, (w - left - h * 0.1f) / (ems.sum() + PILL_PAD * 2 + STAT_GAP * t.stats.size))
        val inset = h * 0.05f
        val gradeW = value(null, t.grade, 0f, 0f, size)
        val pillStart = left + inset
        val pillEnd = pillStart + (ems[0] + PILL_PAD * 2) * size
        val gradeX = pillStart + (pillEnd - pillStart - gradeW) / 2f
        if (t.gradeColor != null) {
            fill.color = t.gradeColor
            color.drawRoundRect(pillStart, inset, pillEnd, h - inset, h * 0.16f, h * 0.16f, fill)
            value(color, t.grade, gradeX, mid, size, onColor(t.gradeColor))
        } else value(ink, t.grade, gradeX, mid, size)
        if (t.stats.isEmpty()) return
        val gap = (w - pillEnd - ems.drop(1).sum() * size) / t.stats.size
        var x = pillEnd + gap / 2f
        for ((i, s) in t.stats.withIndex()) {
            value(ink, s, x, mid, size)
            x += ems[i + 1] * size + gap
        }
    }

    /** Icon and value per cell, on its zone colour if any; one size for all: the largest that fits. */
    private fun drawStrip(context: Context, color: Canvas, ink: Canvas, cells: List<StripCell>, w: Float, top: Float, h: Float) {
        if (cells.isEmpty()) return
        val cellW = w / cells.size
        // At least 3 digits counted, so 99 -> 100 does not change the size.
        val em = maxOf(cells.maxOf { em(it.text) }, em("000"))
        val pills = cells.any { it.color != null }
        val size = minOf(h * 0.98f, (cellW - if (pills) minOf(h * 0.3f, cellW * 0.12f) else h * 0.2f) / (ICON + ICON_GAP + em))
        val margin = h * 0.04f
        val pillTop = top + h * 0.14f // keeps the colour apart from the graph's
        val mid = if (pills) (pillTop + top + h - margin) / 2f else top + h / 2f
        for ((i, cell) in cells.withIndex()) {
            val textW = em(cell.text) * size
            val icon = size * ICON
            val x = cellW * i + (cellW - icon - size * ICON_GAP - textW) / 2f
            val c = if (cell.color == null) ink else color
            val on = cell.color?.let { onColor(it) } ?: Color.BLACK
            if (cell.color != null) {
                fill.color = cell.color
                c.drawRoundRect(cellW * i + margin, pillTop, cellW * (i + 1) - margin, top + h - margin, h * 0.16f, h * 0.16f, fill)
            }
            icons.getOrPut(cell.icon) { ContextCompat.getDrawable(context, cell.icon)?.mutate() }?.apply {
                setTint(on)
                setBounds(x.roundToInt(), (mid - icon / 2f).roundToInt(), (x + icon).roundToInt(), (mid + icon / 2f).roundToInt())
                draw(c)
            }
            write(c, cell.text, x + icon + size * ICON_GAP, mid, size, on)
            if (i > 0 && cell.color == null && cells[i - 1].color == null) divider(ink, cellW * i, top, h)
        }
    }

    private fun drawGraph(
        c: Canvas, ink: Canvas, window: ProfileWindow, nextStartM: Double?, markerDimmed: Boolean, blockMeters: Int,
        fallback: Int, w: Float, h: Float,
    ) {
        val span = window.toM - window.fromM
        var minE = Double.MAX_VALUE
        var maxE = -Double.MAX_VALUE
        for (b in window.blocks) {
            val e2 = b.elevStartM + b.grade * b.lengthM / 100.0
            minE = minOf(minE, b.elevStartM, e2)
            maxE = maxOf(maxE, b.elevStartM, e2)
        }
        val eRange = (maxE - minE).coerceAtLeast(1.0)
        // The relief takes nearly the whole height: a band under it for the grade labels left the ramps flat.
        val count = climbSectionCount(w.toInt())
        val labelSize = minOf(h * 0.6f, w / count * 0.73f) // two digits and their margins
        val labelH = labelSize * 0.82f // digits and their margins
        val foot = if (window.inClimb) h * 0.05f else 0f
        val drawH = h * 0.96f - foot
        val pos = window.posM.coerceIn(window.fromM, window.toM)
        fun xOf(d: Double) = ((d - window.fromM) / span * w).toFloat()
        fun yOfElev(e: Double) = h - 1f - foot - ((e - minE) / eRange * (drawH - 1f)).toFloat()
        fun yOf(d: Double) = yOfElev(elevationAt(window.blocks, d))
        fun roadTo(from: Double, to: Double) {
            for (b in window.blocks) {
                val end = b.startM + b.lengthM
                if (end >= to) break
                // The block's own end, not a search per point: long routes have thousands of blocks.
                if (end > from) path.lineTo(xOf(end), yOfElev(b.elevStartM + b.grade * b.lengthM / 100.0))
            }
            path.lineTo(xOf(to), yOf(to))
        }
        fun area(from: Double, to: Double, color: Int) {
            if (to <= from) return
            path.rewind()
            path.moveTo(xOf(from), h); path.lineTo(xOf(from), yOf(from))
            roadTo(from, to)
            path.lineTo(xOf(to), h); path.close()
            fill.color = color
            c.drawPath(path, fill)
        }

        // On a climb, sections with room for their grade; on the whole route, blocks merged to at least ~4 px.
        val sectionM = climbSectionM(span, blockMeters.toDouble(), count)
        val sections = if (window.inClimb) climbSections(window, sectionM)
            else mergeBlocks(window.blocks, span * 4.0 / w)
        // Not the usual length (a long climb drawn whole): say it, in the sky over its foot.
        val lengthText = if (window.inClimb && sectionM > blockMeters) "${sectionM.roundToInt()} m" else null
        val lengthSize = labelSize * 0.65f
        val lengthEnd = if (lengthText == null) 0f else w * 0.03f + em(lengthText) * lengthSize
        if (lengthText != null) write(ink, lengthText, w * 0.015f, lengthSize * 0.5f, lengthSize)
        val ridden = window.ridden ?: listOf(window.fromM to pos)
        for (s in sections) {
            val end = s.startM + s.lengthM
            val color = getZone(slopeZones, s.grade)?.let { zoneColors[it.ordinal] } ?: fallback
            // Ridden part: on a climb its own colour faded, on the whole route grey.
            for ((a, b, done) in splitRidden(s.startM, end, ridden))
                area(a, b, if (!done) color else if (window.inClimb) (color and 0x00FFFFFF) or 0x66000000 else DONE)
            val from = maxOf(s.startM, pos)
            if (!window.inClimb) continue
            val half = w * 0.004f
            if (s.startM > window.fromM) c.drawRect(xOf(s.startM) - half, 0f, xOf(s.startM) + half, h, erase)
            if (end <= pos) continue
            // Whole numbers: they fit much larger than "11.5"; the header has the exact grade. Centred in what
            // is left of the section, dropped when it does not fit there clear of the marker line. Inside the
            // colour, or over the road where the profile is still too low for it.
            val label = s.grade.roundToInt().toString()
            val room = xOf(end) - xOf(from) - labelSize * (if (from == pos) 0.4f else 0.15f)
            // A little smaller rather than missing ("-11"): a dip has the colour of a ramp, only its sign tells them apart.
            val size = if (from == pos) labelSize else labelSize * (room / (em(label) * labelSize)).coerceIn(0.7f, 1f)
            val labelW = em(label) * size
            if (labelW <= room + 0.01f) {
                val x = (xOf(from) + xOf(end) - labelW) / 2f
                val road = (0..4).map { yOf(window.fromM + (x + labelW * it / 4f) / w * span) }
                val area = h - road.max()
                val sky = road.min()
                if (area >= labelH || area >= sky) write(c, label, x, h - labelSize * 0.42f, size, onColor(color))
                else {
                    val y = (sky - labelSize * 0.46f).coerceAtLeast(labelSize * 0.38f)
                    if (x > lengthEnd || y - size * 0.38f > lengthSize) write(ink, label, x, y, size)
                }
            }
        }
        path.rewind()
        path.moveTo(xOf(window.fromM), yOf(window.fromM))
        roadTo(window.fromM, window.toM)
        stroke.color = Color.BLACK; stroke.strokeWidth = w * 0.009f
        ink.drawPath(path, stroke)

        val next = if (window.inClimb || nextStartM == null) null else window.blocks.firstOrNull { abs(it.startM - nextStartM) < 0.5 }
        if (next != null) {
            stroke.pathEffect = DASH
            outlined(w * 0.004f) { c.drawRect(xOf(next.startM), 1f, xOf(next.startM + next.lengthM), h - 1f, stroke) }
            stroke.pathEffect = null
        }

        if (!window.marker) return
        val alpha = if (markerDimmed) 128 else 255
        val mx = xOf(pos)
        val r = minOf(h * 0.08f + 3f, w * 0.025f)
        val my = yOf(pos).coerceIn(r * 1.2f, h - r * 1.2f)
        val line = w * 0.006f
        outlined(line, alpha) { c.drawLine(mx, 0f, mx, h, stroke) }
        fill.color = Color.WHITE; fill.alpha = alpha
        c.drawCircle(mx, my, r, fill)
        stroke.color = Color.BLACK; stroke.alpha = alpha; stroke.strokeWidth = r * 0.4f
        c.drawCircle(mx, my, r, stroke)
        stroke.alpha = 255
        // The ink lies over the colours: open it where the marker is.
        ink.drawRect(mx - line * 1.1f, 0f, mx + line * 1.1f, h, erase)
        ink.drawCircle(mx, my, r * 1.2f, erase)
    }

    /** Draws [draw] twice with [stroke]: a wider black pass, then white on top; visible on both themes. */
    private inline fun outlined(width: Float, alpha: Int = 255, draw: () -> Unit) {
        stroke.color = Color.BLACK; stroke.alpha = alpha; stroke.strokeWidth = width * 2.2f
        draw()
        stroke.color = Color.WHITE; stroke.alpha = alpha; stroke.strokeWidth = width
        draw()
        stroke.alpha = 255
    }

    private companion object {
        const val PILL_PAD = 0.12f  // ems
        const val STAT_GAP = 0.3f
        const val ICON = 0.72f
        const val ICON_GAP = 0.14f
        val DONE = Color.parseColor("#4A4A4A")
        val DASH = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
}
