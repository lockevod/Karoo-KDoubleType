package com.enderthor.kCustomField.datatype

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.core.content.ContextCompat
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.Zone
import com.enderthor.kCustomField.extensions.getZone
import com.enderthor.kCustomField.extensions.slopeZones
import kotlin.math.roundToInt

/**
 * Draws the climb profile into two reused bitmaps, alternating per render: a RemoteViews handed out for the
 * previous frame (the carousel parcels it later) is never drawn over by the next one. Not thread-safe: one per view.
 */
class ClimbProfileRenderer(private val topHeadroomFraction: Float = 0.4f) {
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private val canvases = arrayOfNulls<Canvas>(2)
    private var current = 0
    private var placeholder: Bitmap? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val zoneColors = IntArray(Zone.entries.size)

    fun render(
        context: Context,
        window: ProfileWindow,
        nextBlock: NextBlock?,
        widthPx: Int,
        heightPx: Int,
        markerDimmed: Boolean,
    ): Bitmap {
        if (widthPx <= 0 || heightPx <= 0) {
            return placeholder ?: Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565).also { placeholder = it }
        }
        // Draw into the back buffer; it becomes current only once the draw succeeded.
        val idx = 1 - current
        var bmp = bitmaps[idx]
        if (bmp == null || bmp.width != widthPx || bmp.height != heightPx) {
            // never recycle: a pending RemoteViews may still parcel the old bitmap; GC frees it
            // ARGB: a transparent background lets the Karoo's light/dark field background show through
            bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            bitmaps[idx] = bmp
            canvases[idx] = Canvas(bmp)
        }
        val c = canvases[idx]!!
        // colours resolved once per frame, never per block
        for (z in Zone.entries) zoneColors[z.ordinal] = com.enderthor.kCustomField.extensions.graphicZoneColor(context, z)
        val fallback = ContextCompat.getColor(context, R.color.zone7)

        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        val span = window.toM - window.fromM
        val h = heightPx.toFloat()
        val w = widthPx.toFloat()
        if (span <= 0 || window.blocks.isEmpty()) { current = idx; return bmp }

        var minE = Double.MAX_VALUE
        var maxE = -Double.MAX_VALUE
        for (b in window.blocks) {
            val e2 = b.elevStartM + b.grade * b.lengthM / 100.0
            minE = minOf(minE, b.elevStartM, e2)
            maxE = maxOf(maxE, b.elevStartM, e2)
        }
        val eRange = (maxE - minE).coerceAtLeast(1.0)
        val drawH = h * (1f - topHeadroomFraction)
        fun xOf(d: Double) = ((d - window.fromM) / span * w).toFloat()
        fun yOf(e: Double) = h - 1f - ((e - minE) / eRange * (drawH - 1f)).toFloat()

        fun trapezoid(x0: Float, y0: Float, x1: Float, y1: Float, color: Int) {
            path.rewind()
            path.moveTo(x0, h); path.lineTo(x0, y0); path.lineTo(x1, y1); path.lineTo(x1, h); path.close()
            fill.color = color
            c.drawPath(path, fill)
        }

        // Long windows (rest of the route): merge blocks narrower than ~4 px, or 100 m blocks become noise.
        // On a climb: ~10 sections like the Karoo's climb panel, each labelled with its grade ahead of the rider.
        val minLen = if (window.inClimb) maxOf(span * 4.0 / w, climbSectionM(span)) else span * 4.0 / w
        val sections = mergeBlocks(window.blocks, minLen)
        for (b in sections) {
            val end = b.startM + b.lengthM
            val color = getZone(slopeZones, b.grade)?.let { zoneColors[it.ordinal] } ?: fallback
            if (end <= window.posM) {
                drawBlock(b, b.startM, end, DONE, ::xOf, ::yOf, ::trapezoid)
            } else if (b.startM >= window.posM) {
                drawBlock(b, b.startM, end, color, ::xOf, ::yOf, ::trapezoid)
            } else {
                drawBlock(b, b.startM, window.posM, DONE, ::xOf, ::yOf, ::trapezoid)
                drawBlock(b, window.posM, end, color, ::xOf, ::yOf, ::trapezoid)
            }
        }

        if (nextBlock != null) {
            val nb = window.blocks.firstOrNull { kotlin.math.abs(it.startM - (window.posM + nextBlock.metresUntil)) < 0.5 }
            if (nb != null) {
                stroke.pathEffect = DASH
                // black under white: visible on both the light and the dark background
                outlined(h * 0.012f + 1f) { c.drawRect(xOf(nb.startM), 1f, xOf(nb.startM + nb.lengthM), h - 1f, stroke) }
                stroke.pathEffect = null
            }
        }

        if (window.inClimb) {
            text.textSize = (h * 0.24f).coerceAtLeast(12f)
            for (b in sections) {
                val end = b.startM + b.lengthM
                if (end <= window.posM) continue
                val x0 = xOf(maxOf(b.startM, window.posM)); val x1 = xOf(end)
                val label = "${b.grade.roundToInt()}%"
                if (x1 - x0 < text.measureText(label) + 4f) continue
                val top = minOf(yOf(b.elevStartM), yOf(b.elevStartM + b.grade * b.lengthM / 100.0))
                val y = (top - 3f).coerceAtLeast(text.textSize + 1f)
                // black outline under white: readable on both themes and over any section colour
                text.style = Paint.Style.STROKE; text.strokeWidth = text.textSize * 0.18f; text.color = Color.BLACK
                c.drawText(label, (x0 + x1) / 2f, y, text)
                text.style = Paint.Style.FILL; text.color = Color.WHITE
                c.drawText(label, (x0 + x1) / 2f, y, text)
            }
        }

        val alpha = if (markerDimmed) 128 else 255
        val mx = xOf(window.posM.coerceIn(window.fromM, window.toM))
        val rb = window.blocks.firstOrNull { window.posM >= it.startM && window.posM <= it.startM + it.lengthM }
            ?: if (window.posM < window.blocks.first().startM) window.blocks.first() else window.blocks.last()
        val my = yOf(rb.elevStartM + rb.grade * (window.posM - rb.startM) / 100.0).coerceIn(0f, h)
        val r = h * 0.045f + 2f
        outlined(h * 0.012f + 1f, alpha) { c.drawLine(mx, 0f, mx, h, stroke) }
        fill.color = Color.WHITE; fill.alpha = alpha
        c.drawCircle(mx, my, r, fill)
        stroke.color = Color.BLACK; stroke.alpha = alpha; stroke.strokeWidth = r * 0.4f
        c.drawCircle(mx, my, r, stroke)
        stroke.alpha = 255
        current = idx
        return bmp
    }

    /** Draws [draw] twice with [stroke]: a wider black pass, then white on top. */
    private inline fun outlined(width: Float, alpha: Int = 255, draw: () -> Unit) {
        stroke.color = Color.BLACK; stroke.alpha = alpha; stroke.strokeWidth = width * 2.2f
        draw()
        stroke.color = Color.WHITE; stroke.alpha = alpha; stroke.strokeWidth = width
        draw()
    }

    private inline fun drawBlock(
        b: ProfileBlock, from: Double, to: Double, color: Int,
        xOf: (Double) -> Float, yOf: (Double) -> Float,
        trap: (Float, Float, Float, Float, Int) -> Unit,
    ) {
        trap(
            xOf(from), yOf(b.elevStartM + b.grade * (from - b.startM) / 100.0),
            xOf(to), yOf(b.elevStartM + b.grade * (to - b.startM) / 100.0), color,
        )
    }

    fun release() {
        bitmaps.fill(null)
        canvases.fill(null)
        placeholder = null
    }

    private companion object {
        val DONE = Color.parseColor("#4A4A4A")
        val DASH = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
}
