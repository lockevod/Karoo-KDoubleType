package com.enderthor.kCustomField.datatype

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.core.graphics.ColorUtils
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize

// A frame is replaced by the next one within a second at the latest.
private const val REUSE_MS = 1_500L

// Bitmaps travel in every updateView: cap the pixels, the host scales them up.
private const val MAX_BITMAP_PIXELS = 120_000.0

/** Factor from slot pixels to bitmap pixels, 1 for the common slots. */
fun bitmapScale(slotW: Int, slotH: Int): Double =
    minOf(1.0, kotlin.math.sqrt(MAX_BITMAP_PIXELS / (slotW.toDouble() * slotH).coerceAtLeast(1.0)))

/**
 * Slot pixels on the left that the Karoo's radar lane covers: 20 dp (37.5 px) from the screen's edge, where the
 * field starts 3 px in. Only full width: a narrower slot may be on the right, and nothing tells which.
 */
fun radarPx(slotW: Int): Int = if (slotW > 400) 36 else 0

/** [color]: the same in both themes. [ink]: alpha only, tinted by the host with the day/night text colour. */
internal class FieldBitmaps(val color: Bitmap, val ink: Bitmap)

/** Shows a painted field; the host tints the ink, so it follows its day/night like any text. */
@Composable
internal fun PaintedField(b: FieldBitmaps, description: String) {
    Box(modifier = GlanceModifier.fillMaxSize()) {
        Image(ImageProvider(b.color), contentDescription = description,
            modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Image(ImageProvider(b.ink), contentDescription = null, modifier = GlanceModifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(TextDayNight))
    }
}

/** Black, or white on the dark zones (red, purple), where black is hard to read. */
internal fun onColor(color: Int): Int = if (ColorUtils.calculateLuminance(color) < 0.179) Color.WHITE else Color.BLACK

/**
 * Base of the graphical fields. Numbers are drawn and not TextViews because a text line wastes ~30 % of its
 * height; drawn, the digits fill their row and always fit. Two reused sets of bitmaps, alternating per render:
 * a RemoteViews handed out for the previous frame (the carousel parcels it later) is never drawn over by the
 * next one. Not thread-safe: one painter per view.
 */
internal abstract class FieldPainter {
    private val sets = arrayOfNulls<FieldBitmaps>(2)
    private val usedAt = LongArray(2)
    private var current = 0
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    protected val erase = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    protected val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL) // IBM Plex Bold on the Karoo
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    protected val path = Path()
    private val bounds = Rect()

    /** Clears the back set, lets [draw] paint it (colour canvas, ink canvas) and makes it current once drawn. */
    protected fun paint(width: Int, height: Int, draw: (Canvas, Canvas) -> Unit): FieldBitmaps {
        val idx = 1 - current
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        // never recycle: a pending RemoteViews may still parcel the old bitmaps; GC frees them
        // Renders can run back to back when a carousel view starts: a set just handed out may still be waiting there.
        val now = SystemClock.elapsedRealtime()
        val set = sets[idx]?.takeIf { it.color.width == w && it.color.height == h && now - usedAt[idx] >= REUSE_MS } ?: FieldBitmaps(
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8),
        ).also { sets[idx] = it }
        set.color.eraseColor(Color.TRANSPARENT)
        set.ink.eraseColor(Color.TRANSPARENT)
        draw(Canvas(set.color), Canvas(set.ink))
        usedAt[idx] = now
        current = idx
        return set
    }

    fun release() = sets.fill(null)

    /** Width in ems. */
    protected fun em(s: String): Float { text.textSize = 100f; return text.measureText(s) / 100f }

    /** Text vertically centred by its digits on [centerY], from [x]. */
    protected fun write(c: Canvas, s: String, x: Float, centerY: Float, size: Float, color: Int = Color.BLACK) {
        text.textSize = size
        text.getTextBounds("0", 0, 1, bounds)
        text.color = color
        c.drawText(s, x, centerY + bounds.height() / 2f, text)
    }

    /**
     * "12.4 km": number at [size], unit at [unitScale] of it on the same baseline. Returns the width; draws
     * only if [c] is given.
     */
    protected fun value(c: Canvas?, s: String, x: Float, centerY: Float, size: Float, color: Int = Color.BLACK, unitScale: Float = 0.45f): Float {
        val number = s.substringBeforeLast(' ')
        val unit = if (' ' in s) s.substringAfterLast(' ') else ""
        text.textSize = size
        val numberW = text.measureText(number)
        text.getTextBounds("0", 0, 1, bounds)
        val baseline = centerY + bounds.height() / 2f
        text.color = color
        c?.drawText(number, x, baseline, text)
        if (unit.isEmpty()) return numberW
        text.textSize = size * unitScale
        val gap = size * 0.05f
        c?.drawText(unit, x + numberW + gap, baseline, text)
        return numberW + gap + text.measureText(unit)
    }

    /** Edge in the text colour: pale fills (yellow, grey) vanish on white in the sun. */
    protected fun outline(ink: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) =
        ink.drawRoundRect(l + 1f, t + 1f, r - 1f, b - 1f, radius, radius, edge)

    /** Vertical divider between cells. */
    protected fun divider(ink: Canvas, x: Float, top: Float, h: Float) {
        fill.color = Color.BLACK
        ink.drawRect(x - 1f, top + h * 0.15f, x + 1f, top + h * 0.85f, fill)
    }

    /**
     * Zone bar: one segment per zone, the current one full height and wide enough for its [label], with a notch
     * that travels along it towards the next zone.
     */
    protected fun zoneBar(
        c: Canvas, ink: Canvas, segments: List<Int>, marker: Float?, label: String?, x: Float, top: Float, w: Float, h: Float,
    ) {
        if (segments.isEmpty() || w <= 0f || h <= 0f) return
        val n = segments.size
        val cur = currentSegment(marker, n)
        val gap = w * 0.012f
        val free = w - gap * (n - 1)
        val textSize = h * 0.95f
        val curW = if (cur == null || label == null) free / n
            else (em(label) * textSize + h * 0.35f).coerceIn(free / n, maxOf(free / n, free * 0.5f))
        val otherW = if (n > 1) (free - (if (cur == null) free / n else curW)) / (n - 1) else free
        // Below ~0.5 mm the notch cannot be seen: its room goes to the label.
        val notch = if (cur == null || h < 40f) 0f else h * 0.16f
        var left = x
        segments.forEachIndexed { i, color ->
            val segW = if (i == cur) curW else otherW
            val t = if (i == cur) top + notch else top + notch + (h - notch) * 0.22f
            val b = if (i == cur) top + h else top + h - (h - notch) * 0.22f
            fill.color = color
            val r = minOf(segW, b - t) * 0.22f
            c.drawRoundRect(left, t, left + segW, b, r, r, fill)
            outline(ink, left, t, left + segW, b, r)
            if (i == cur && label != null) {
                val size = minOf(textSize, segW * 0.86f / em(label))
                write(c, label, left + (segW - em(label) * size) / 2f, (t + b) / 2f, size, onColor(color))
            }
            if (i == cur && marker != null && notch > 0f) {
                val at = left + (marker * n - i).coerceIn(0f, 1f) * segW
                val half = notch * 0.9f
                val mx = at.coerceIn(left + half, maxOf(left + half, left + segW - half))
                path.rewind()
                path.moveTo(mx - half, top); path.lineTo(mx + half, top); path.lineTo(mx, top + notch); path.close()
                fill.color = Color.BLACK
                ink.drawPath(path, fill)
            }
            left += segW + gap
        }
    }
}
