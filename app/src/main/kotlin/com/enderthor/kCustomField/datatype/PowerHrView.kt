package com.enderthor.kCustomField.datatype

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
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
 * Main value font (sp), as large as the height allows but never wider than the row: [mainChars] digits,
 * the unit and the zone pill must fit in [wDp] (bold digits ≈ 0.62 em, small text ≈ 0.6 em).
 */
fun mainFontSp(wDp: Float, hDp: Float, mainChars: Int, unitChars: Int, small: Float): Float {
    val side = (unitChars + 1) * 0.6f * small + (2 * 0.62f * small + 16f) + 8f
    val byWidth = (wDp - side) / (mainChars * 0.62f)
    return minOf(hDp * 0.36f, byWidth).coerceIn(16f, 64f)
}

/** Coupling presentation: "+3 %", "+3 % cal" while calibrating, "--" without a value; " FTP?" is appended (even to "--") when the FTP looks wrong. */
fun couplingText(s: CouplingSnapshot): String {
    val p = s.percent
    val base = if (s.state == DisplayState.NO_VALUE || p == null) "--" else {
        val v = "${formatCoupling(p.toDouble())} %"
        if (s.state == DisplayState.CURRENT_CAL) "$v cal" else v
    }
    return if (s.ftpWarning) "$base FTP?" else base
}

/** Coupling text colour: grey when retained, band colour when personal; null = default colour. */
fun couplingColor(s: CouplingSnapshot): Int? =
    if (s.state == DisplayState.RETAINED) COUPLING_RETAINED_COLOR else couplingBandColor(s)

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
private val GREY = androidx.glance.color.ColorProvider(day = Color(0xFF616161.toInt()), night = Color(0xFF9E9E9E.toInt()))
private val TRACK = androidx.glance.color.ColorProvider(day = Color(0xFFCFCFCF.toInt()), night = Color(0xFF5A5A5A.toInt()))

/** Style A: value + unit and zone pill, zone bar with marker, optional W′ battery, strip of secondaries. */
@Composable
fun PowerHrContent(frame: PowerHrFrame, widthPx: Int, heightPx: Int, density: Float) {
    val d = density.coerceAtLeast(0.1f)
    val wDp = widthPx / d
    val hDp = heightPx / d
    val pad = 4f
    val small = (hDp * 0.09f).coerceIn(11f, 18f)
    // Fixed digit count per field (4 for watts, 3 for bpm) so the size does not jump with the value.
    val big = mainFontSp(wDp - 2 * pad, hDp, if (frame.unit == "W") 4 else 3, frame.unit.length, small)
    val cellValue = (hDp * 0.15f).coerceIn(13f, 26f)
    val barH = (hDp * 0.07f).coerceIn(4f, 10f)
    val innerW = (wDp - 2 * pad).coerceAtLeast(1f)
    val markerW = 3f / d

    Column(modifier = GlanceModifier.fillMaxSize().padding(horizontal = pad.dp, vertical = 2.dp)) {
        Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            Text(frame.main, maxLines = 1, style = TextStyle(color = TEXT, fontSize = big.sp, fontWeight = FontWeight.Bold))
            Text(" ${frame.unit}", maxLines = 1, style = TextStyle(color = GREY, fontSize = small.sp))
            Spacer(modifier = GlanceModifier.defaultWeight())
            if (frame.zoneLabel != null && frame.zoneColor != null) {
                Box(modifier = GlanceModifier.background(Color(frame.zoneColor)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text(frame.zoneLabel, maxLines = 1,
                        style = TextStyle(color = ColorProvider(Color.Black), fontSize = small.sp, fontWeight = FontWeight.Bold))
                }
            }
        }
        if (frame.segments.isNotEmpty()) {
            Box(modifier = GlanceModifier.fillMaxWidth().height(barH.dp)) {
                Row(modifier = GlanceModifier.fillMaxSize()) {
                    frame.segments.forEach { c ->
                        Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight().background(Color(c))) {}
                    }
                }
                frame.marker?.let { f ->
                    Row(modifier = GlanceModifier.fillMaxSize()) {
                        Spacer(modifier = GlanceModifier.width(markerOffset(f, innerW, markerW).dp))
                        Box(modifier = GlanceModifier.width(markerW.dp).fillMaxHeight().background(TEXT)) {}
                    }
                }
            }
        }
        if (frame.showWPrime) {
            // Label and value in bold, a contrasting track and a taller bar: readable on both themes.
            val wpH = (hDp * 0.09f).coerceIn(6f, 14f)
            val labelW = small * 1.8f
            val pctW = small * 3.4f // "100%" plus margin
            val trackW = (innerW - labelW - pctW).coerceAtLeast(1f)
            Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("W′", maxLines = 1, modifier = GlanceModifier.width(labelW.dp),
                    style = TextStyle(color = TEXT, fontSize = small.sp, fontWeight = FontWeight.Bold))
                Box(modifier = GlanceModifier.width(trackW.dp).height(wpH.dp).background(TRACK)) {
                    val fill = ((frame.wprime ?: 0).coerceIn(0, 100) / 100f) * trackW
                    if (fill > 0f) Box(modifier = GlanceModifier.width(fill.dp).fillMaxHeight().background(Color(frame.wprimeColor))) {}
                }
                Text(frame.wprime?.let { "$it%" } ?: "--", maxLines = 1, modifier = GlanceModifier.width(pctW.dp).padding(start = 4.dp),
                    style = TextStyle(color = TEXT, fontSize = small.sp, fontWeight = FontWeight.Bold))
            }
        }
        Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp)) {
            frame.cells.forEach { c ->
                Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(c.label, maxLines = 1, style = TextStyle(color = GREY, fontSize = small.sp))
                    Text(c.text, maxLines = 1, style = TextStyle(
                        color = c.color?.let { ColorProvider(Color(it)) } ?: TEXT,
                        fontSize = cellValue.sp, fontWeight = FontWeight.Bold,
                    ))
                }
            }
        }
    }
}
