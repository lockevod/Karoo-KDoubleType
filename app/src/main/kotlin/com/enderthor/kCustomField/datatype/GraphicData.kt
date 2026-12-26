package com.enderthor.kCustomField.datatype

import io.hammerhead.karooext.models.BatteryStatus
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import java.util.Locale
import kotlin.math.roundToInt

// Pure data rules of the graphical fields (JVM-tested in GraphicDataTest).

private fun values(state: Any?): Map<String, Double> = (state as? StreamState.Streaming)?.dataPoint?.values.orEmpty()

/** One side of the drivetrain; position 1 is the small ring / the largest sprocket. Teeth and count are optional in the SDK. */
data class Gear(val position: Int, val count: Int?, val teeth: Int?)

private fun gear(v: Map<String, Double>, position: String, max: String, teeth: String): Gear? {
    fun int(key: String) = v[key]?.takeIf { it.isFinite() }?.roundToInt()?.takeIf { it > 0 }
    val p = int(position) ?: return null
    return Gear(p, int(max)?.takeIf { it in p..16 }, int(teeth))
}

/** Front and rear gear of a SHIFTING_GEARS state, null when unknown (front is also missing on some 1x groupsets). */
fun gearsOf(state: Any?): Pair<Gear?, Gear?> = values(state).let {
    val f = DataType.Field
    gear(it, f.SHIFTING_FRONT_GEAR, f.SHIFTING_FRONT_GEAR_MAX, f.SHIFTING_FRONT_GEAR_TEETH) to
        gear(it, f.SHIFTING_REAR_GEAR, f.SHIFTING_REAR_GEAR_MAX, f.SHIFTING_REAR_GEAR_TEETH)
}

/** "50×17"; positions ("F2 R7", so they do not read as teeth) unless the teeth of both sides are known: the two are never mixed. */
fun gearText(front: Gear?, rear: Gear?): String {
    val sides = listOfNotNull(front, rear)
    if (rear == null) return "--"
    if (sides.all { it.teeth != null }) return sides.joinToString("×") { it.teeth.toString() }
    // No-break space: a normal one separates a value from its unit.
    return listOfNotNull(front?.let { "F${it.position}" }, "R${rear.position}").joinToString("\u00A0")
}

fun gearRatio(front: Gear?, rear: Gear?): Double? {
    val f = front?.teeth ?: return null
    return f / (rear?.teeth ?: return null).toDouble()
}

/** Weakest battery reported. The SDK sends a [BatteryStatus] level, not a percentage. */
fun shiftingBattery(state: Any?): BatteryStatus? = values(state).let { v ->
    listOf(
        DataType.Field.SHIFTING_BATTERY_STATUS,
        DataType.Field.SHIFTING_BATTERY_STATUS_FRONT_DERAILLEUR,
        DataType.Field.SHIFTING_BATTERY_STATUS_REAR_DERAILLEUR,
    ).mapNotNull { v[it]?.takeIf(Double::isFinite)?.toInt() }.filter { it in 0 until BatteryStatus.INVALID.ordinal }.maxOrNull()?.let { BatteryStatus.entries[it] }
}

fun batteryText(b: BatteryStatus?): String = when (b) {
    null, BatteryStatus.INVALID -> "--"
    BatteryStatus.NEW -> "FULL"
    BatteryStatus.CRITICAL -> "CRIT"
    else -> b.name
}

/** Length of the route being navigated, and whether the rider is off it (the remaining distance is then not along it). */
/** [ridden]: stretches of the route really ridden, and [posM] the last place on it, both from GPS; null = unknown. */
data class RouteLength(
    val meters: Double, val rejoining: Boolean, val ridden: List<Pair<Double, Double>>? = null, val posM: Double? = null,
    val lost: Boolean = false, val atMs: Long = 0,
)

/**
 * Ridden part of the route (0..1), measured on the route: the ride's distance also counts what was ridden before
 * loading it. Null when unknown.
 */
fun routeFraction(route: RouteLength?, remainingM: Double?, nowMs: Long = 0): Float? {
    if (route == null || route.meters <= 0.0 || remainingM == null || remainingM <= 0.0) return null
    val karoo = remainingM.takeIf { !route.rejoining }?.let { (route.meters - it).coerceAtLeast(0.0) }
    val ridden = route.ridden ?: return karoo?.let { (it / route.meters).toFloat() }
    // Done of what this ride does of the route: what was skipped does not count, what is ahead but already ridden
    // (joined a loop halfway, another lap) is not left, and it ends at 1. Without GPS only the position changes its source.
    val fresh = !route.lost && nowMs - route.atMs < GPS_FRESH_MS
    val pos = (if (fresh) route.posM ?: karoo else karoo ?: route.posM) ?: return null
    val done = ridden.sumOf { it.second - it.first }
    val left = splitRidden(pos, route.meters, ridden).sumOf { (from, to, r) -> if (r) 0.0 else to - from }
    return if (done + left <= 0) 0f else (done / (done + left)).toFloat()
}

/** Without a route the route metrics have nothing to say: other metrics take their cells, unless already shown. */
fun withoutRoute(cells: List<KarooAction>): List<KarooAction> = cells.map { a ->
    val other = when (a) {
        KarooAction.DISTANCE_REMAIN -> KarooAction.MAX_SPEED
        KarooAction.TIMETODEST -> KarooAction.SPEED_LAP
        else -> a
    }
    if (other in cells) a else other
}

/** One decimal, as the generic fields: distances are truncated (like the Karoo's own field), the rest rounded. */
fun oneDecimal(a: KarooAction, value: Double?): String =
    if (value == null) "--" else String.format(Locale.US, "%.1f", truncateDistance(a, value, isInt = false, isClimb = false))

/** Value in the rider's units; null when there is no data, never 0 for missing. */
fun shownValue(state: Any?, a: KarooAction, unit: UserProfile.PreferredUnit.UnitType): Double? =
    if (climbRawValue(state, a) == null) null else convertValue(state as StreamState, a.convert, unit, a.action)

private fun tenths(v: Double) = (v * 10).roundToInt() / 10.0

/** Speed against the average as shown (tenths), signed: "+2.1", whole from 10 up ("-12") to fit its band. Null without both (the average is 0 until the ride moves). */
fun speedDelta(speed: Double?, average: Double?): String? {
    if (speed == null || average == null || tenths(average) <= 0.0) return null
    val d = tenths(tenths(speed) - tenths(average))
    return if (kotlin.math.abs(d) >= 10) String.format(Locale.US, "%+d", d.roundToInt()) else String.format(Locale.US, "%+.1f", d)
}

/** Bands of the speed bar, slower to faster than the average: oranges, grey around it (within 5 %), greens. */
val SPEED_BANDS = listOf(0xFFE8501C, 0xFFF9743F, 0xFFFBB38F, 0xFFCFCFCF, 0xFF9AEBC6, 0xFF1FD98A, 0xFF0FA968).map { it.toInt() }

/**
 * Place of the speed on [SPEED_BANDS] (0..1): each band is 10 % of the average, from 65 % to 135 % of it. Null without both.
 * From the tenths that are shown and in steps of a quarter of a band: the exact place would give a new frame every second.
 */
fun speedBandMarker(speed: Double?, average: Double?): Float? {
    if (speed == null || average == null || tenths(average) <= 0.0) return null
    val steps = SPEED_BANDS.size * 4
    return ((tenths(speed) / tenths(average) - 0.65) / 0.7 * steps).toInt().coerceIn(0, steps - 1) / steps.toFloat()
}

/** Value as its cell shows it, so that colour and number never disagree: whole W and bpm, grade in tenths (halves away from zero, as "%.1f"). */
fun cellValue(a: KarooAction, raw: Double?): Double? = when {
    raw == null || !raw.isFinite() -> null
    a.zone == "powerZones" || a.zone == "heartRateZones" -> raw.roundToInt().toDouble()
    a.zone == "slopeZones" -> if (raw < 0) -tenths(-raw) else tenths(raw)
    else -> raw
}

/** Colour of a secondary cell: its zone, the descent blue, or none. */
enum class CellTint { NONE, ZONE, DESCENT }

/**
 * [value] comes from [cellValue]. No colour without a value, nor for 0 W or 0 bpm (not pedalling / no reading is
 * not zone 1). A grade from -2 % down is a descent, which must not take the colour of a climb that steep.
 */
fun cellTint(a: KarooAction, value: Double?): CellTint = when {
    value == null -> CellTint.NONE
    a.zone == "slopeZones" -> if (value <= -2.0) CellTint.DESCENT else CellTint.ZONE
    a.zone == "powerZones" || a.zone == "heartRateZones" -> if (value > 0.0) CellTint.ZONE else CellTint.NONE
    else -> CellTint.ZONE
}

/**
 * Descent blues (ARGB): normal, and steep (from -8 %). Only two, because a tag must stand out from both the white
 * day background and the black night one (>= 3:1 each), which leaves a narrow range of blues; the text on them
 * (onColor) is black on the first and white on the second, which also tells them apart.
 */
val DESCENT_BLUES = intArrayOf(0xFF2386D9.toInt(), 0xFF0A5FB0.toInt())

fun descentBlue(value: Double): Int = DESCENT_BLUES[if (value <= -8.0) 1 else 0]
