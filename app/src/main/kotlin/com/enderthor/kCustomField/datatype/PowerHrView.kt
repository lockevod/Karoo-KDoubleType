package com.enderthor.kCustomField.datatype

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import io.hammerhead.karooext.models.UserProfile
import kotlin.math.max
import kotlin.math.roundToInt

// ---- Pure layout decisions (JVM-tested in PowerHrLayoutTest) ----

private const val SMALL_SLOT_PX = 140
const val COUPLING_RETAINED_COLOR = 0xFF9E9E9E.toInt()

/** Secondaries shown in the strip: 2 below 140 px of height, else 3. */
fun secondaryCount(heightPx: Int): Int = if (heightPx < SMALL_SLOT_PX) 2 else 3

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

/** Left offset of the zone marker, kept inside the bar even when the bar is narrower than the marker. */
fun markerOffset(fraction: Float, innerW: Float, markerW: Float): Float =
    (fraction * innerW - markerW / 2).coerceIn(0f, max(0f, innerW - markerW))

/**
 * Width of a bold digit, in em. The Karoo's system font is IBM Plex Sans; "sans-serif-condensed" is only an
 * alias of it there, so there is no narrow face: digits are ~0.6 em.
 */
const val BOLD_DIGIT_EM = 0.6f

/** Digit width used for sizing (same on Karoo 2 and 3 now that no condensed face is assumed). */
const val DIGIT_EM: Float = BOLD_DIGIT_EM

/**
 * Main value font (sp), as large as [maxByHeight] allows but never wider than [wDp]: [mainChars] condensed
 * digits plus the unit (small text ≈ 0.6 em) must fit.
 */
fun mainFontSp(wDp: Float, maxByHeight: Float, mainChars: Int, unitChars: Int, small: Float, digitEm: Float = BOLD_DIGIT_EM): Float {
    val side = (unitChars + 1) * 0.6f * small + 4f
    val byWidth = (wDp - side) / (mainChars * digitEm)
    return minOf(maxByHeight, byWidth).coerceIn(16f, 80f)
}

/** Wide and low slot (map page bottom, 1/3 rows): value and zone bar share one row. */
fun isWideLow(wDp: Float, hDp: Float): Boolean = hDp < 130f && wDp > hDp * 2.2f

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

/** Coupling cell label; the FTP warning goes here ("COUPLING FTP?"), the value cell has no room for it. */
fun couplingLabel(s: CouplingSnapshot): String =
    if (s.ftpWarning) "${KarooAction.COUPLING.label} FTP?" else KarooAction.COUPLING.label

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
    else -> a.label
}

/** Secondary value text: "--" when missing, IF with 2 decimals, everything else as an integer. */
fun secondaryText(a: KarooAction, value: Double?): String = when {
    value == null -> "--"
    a == KarooAction.IF -> String.format(java.util.Locale.US, "%.2f", value)
    else -> value.roundToInt().toString()
}

// ---- Rendered state (equal frames are not sent) ----

data class PowerHrCell(val label: String, val text: String, val color: Int?)

data class PowerHrFrame(
    val main: String,
    val unit: String,
    val zoneLabel: String?,
    val zoneColor: Int?,
    val segments: List<Int>,
    val marker: Float?,
    val showWPrime: Boolean,
    val wprime: Int?,
    val wprimeColor: Int,
    val cells: List<PowerHrCell>,
)

// Day/night pairs, resolved by the Karoo when it draws the field (follows its light/dark theme).
private val TEXT = TextDayNight
// Labels and units: black by day, white at night (maximum contrast).
private val GREY = androidx.glance.color.ColorProvider(day = Color.Black, night = Color.White)
private val TRACK = androidx.glance.color.ColorProvider(day = Color(0xFFCFCFCF.toInt()), night = Color(0xFF5A5A5A.toInt()))

/**
 * Heaviest system weight: on the Karoo, FontWeight.Bold (700) maps to IBM Plex SemiBold, which read thin by
 * day; "sans-serif-black" (900) is IBM Plex Bold.
 */
internal val BOLD_FONT = androidx.glance.text.FontFamily("sans-serif-black")

/** Rounded zone segments; the current one full height and the rest slimmer, plus a marker line. */
@Composable
private fun ZoneBar(frame: PowerHrFrame, barW: Float, barH: Float, markerW: Float) {
    val cur = currentSegment(frame.marker, frame.segments.size)
    val gap = 2f
    val segW = ((barW - gap * (frame.segments.size - 1)) / frame.segments.size).coerceAtLeast(1f)
    Box(modifier = GlanceModifier.width(barW.dp).height(barH.dp)) {
        Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            frame.segments.forEachIndexed { i, c ->
                if (i > 0) Spacer(modifier = GlanceModifier.width(gap.dp))
                // Never thicker than ~70 % of a segment's width: thick short segments looked like dots.
                val full = minOf(barH, segW * 0.7f)
                val h = if (i == cur) full else full * 0.65f
                Box(modifier = GlanceModifier.width(segW.dp).height(h.dp).cornerRadius((h / 2).dp).background(Color(c))) {}
            }
        }
        frame.marker?.let { f ->
            Row(modifier = GlanceModifier.fillMaxSize()) {
                Spacer(modifier = GlanceModifier.width(markerOffset(f, barW, markerW).dp))
                Box(modifier = GlanceModifier.width(markerW.dp).fillMaxHeight().background(TEXT)) {}
            }
        }
    }
}

/** Value + unit; zone bar beside it in wide/low slots, under it otherwise; optional W′; secondaries with labels and dividers. */
@Composable
fun PowerHrContent(frame: PowerHrFrame, widthPx: Int, heightPx: Int, density: Float) {
    val d = density.coerceAtLeast(0.1f)
    val wDp = widthPx / d
    val hDp = heightPx / d
    val pad = 4f
    val innerW = (wDp - 2 * pad).coerceAtLeast(1f)
    val wide = isWideLow(wDp, hDp)
    val small = (hDp * 0.11f).coerceIn(11f, 16f)
    val digits = if (frame.unit == "W") 4 else 3
    // In wide/low slots the value takes ~45 % of the width, the zone bar the rest.
    val valueMaxW = if (wide) innerW * 0.45f else innerW
    val cellValue = (hDp * 0.22f).coerceIn(14f, 30f)
    // Thicker when the right column has no W′ row under it (HR field).
    val barH = if (wide && !frame.showWPrime) (hDp * 0.18f).coerceIn(10f, 22f) else (hDp * 0.12f).coerceIn(8f, 16f)
    val tagSp = (small * 1.45f).coerceAtMost(cellValue) // zone tag was hard to read
    // The value gets the height the other rows leave; a big line needs ~1.4 em or its top is clipped (seen on device).
    val otherRows = 4f + (small * 1.2f + cellValue * 1.2f + 3f) +
        (if (frame.showWPrime && !wide) small * 1.9f + 3f else 0f) + (if (!wide && frame.segments.isNotEmpty()) barH else 0f)
    val big = mainFontSp(valueMaxW, (hDp - otherRows) / 1.4f, digits, frame.unit.length, small, DIGIT_EM)
    // The value takes only what it needs (digits + unit); in wide slots the zone bar gets the rest.
    val valueW = if (wide) minOf(valueMaxW, digits * DIGIT_EM * big + (frame.unit.length + 1) * 0.6f * small + 6f) else innerW
    val markerW = 3f / d

    @Composable
    fun Value(modifier: GlanceModifier) = Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text(frame.main, maxLines = 1, style = TextStyle(color = TEXT, fontSize = big.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
        Text(frame.unit, maxLines = 1, modifier = GlanceModifier.padding(start = 2.dp, bottom = (big * 0.12f).dp),
            style = TextStyle(color = GREY, fontSize = small.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
    }

    @Composable
    fun ZoneTag() {
        if (frame.zoneLabel != null && frame.zoneColor != null) {
            Box(modifier = GlanceModifier.cornerRadius(8.dp).background(Color(frame.zoneColor)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                Text(frame.zoneLabel, maxLines = 1, style = TextStyle(color = ColorProvider(Color.Black),
                    fontSize = tagSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
            }
        }
    }

    /** W′ battery: bold label and value, contrasting rounded track (readable in both themes). */
    @Composable
    fun WPrime(width: Float) {
        val wpH = (hDp * 0.1f).coerceIn(8f, 14f)
        // Beside the value (wide slots) the column has height to spare: a larger percentage there.
        val pctSp = (small * (if (wide) 1.9f else 1.5f)).coerceAtMost(cellValue)
        val labelW = pctSp * 1.4f
        val pctW = pctSp * 2.9f // "100%" with room for the wider Karoo 2 font
        val trackW = (width - labelW - pctW).coerceAtLeast(1f)
        Row(modifier = GlanceModifier.width(width.dp).padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("W′", maxLines = 1, modifier = GlanceModifier.width(labelW.dp),
                style = TextStyle(color = TEXT, fontSize = pctSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
            Box(modifier = GlanceModifier.width(trackW.dp).height(wpH.dp).cornerRadius((wpH / 2).dp).background(TRACK)) {
                val fill = ((frame.wprime ?: 0).coerceIn(0, 100) / 100f) * trackW
                if (fill > 0f) Box(modifier = GlanceModifier.width(fill.dp).fillMaxHeight().cornerRadius((wpH / 2).dp)
                    .background(Color(frame.wprimeColor))) {}
            }
            Text(frame.wprime?.let { "$it%" } ?: "--", maxLines = 1, modifier = GlanceModifier.width(pctW.dp).padding(start = 4.dp),
                style = TextStyle(color = TEXT, fontSize = pctSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
        }
    }

    Column(modifier = GlanceModifier.fillMaxSize().padding(horizontal = pad.dp, vertical = 2.dp)) {
        if (wide) {
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Value(GlanceModifier.width(valueW.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (frame.segments.isNotEmpty()) {
                        // Zone tag beside the bar, not above it: the W′ row below needs that height.
                        val tagW = if (frame.zoneLabel != null) tagSp * 0.65f * frame.zoneLabel.length + 18f else 0f
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZoneTag()
                            if (tagW > 0f) Spacer(modifier = GlanceModifier.width(4.dp))
                            ZoneBar(frame, (innerW - valueW - tagW - 4f).coerceAtLeast(1f), barH, markerW)
                        }
                    }
                    if (frame.showWPrime) WPrime(innerW - valueW)
                }
            }
        } else {
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Value(GlanceModifier.defaultWeight())
                ZoneTag()
            }
            if (frame.segments.isNotEmpty()) ZoneBar(frame, innerW, barH, markerW)
        }
        if (frame.showWPrime && !wide) WPrime(innerW)
        // Secondaries: small uppercase label over a large condensed value, thin dividers between cells.
        val cellH = small * 1.3f + cellValue * 1.25f
        Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            frame.cells.forEachIndexed { i, c ->
                if (i > 0) Box(modifier = GlanceModifier.width(1.dp).height((cellH * 0.8f).dp).background(GREY)) {}
                Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(c.label.uppercase(), maxLines = 1,
                        style = TextStyle(color = GREY, fontSize = small.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                    if (c.color != null) {
                        // Band colour as a tag with black text: pale colours as text did not read on white.
                        Box(modifier = GlanceModifier.cornerRadius(6.dp).background(Color(c.color)).padding(horizontal = 4.dp)) {
                            Text(c.text, maxLines = 1, style = TextStyle(color = ColorProvider(Color.Black),
                                fontSize = cellValue.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                        }
                    } else Text(c.text, maxLines = 1, style = TextStyle(color = TEXT,
                        fontSize = cellValue.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                }
            }
        }
    }
}
