package com.enderthor.kCustomField.datatype

import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class ProfilePoint(val distM: Double, val elevM: Double)
data class ProfileBlock(val startM: Double, val lengthM: Double, val grade: Double, val elevStartM: Double)
data class ClimbSpan(val startM: Double, val lengthM: Double)
data class ProfileWindow(
    val blocks: List<ProfileBlock>,
    val fromM: Double,
    val toM: Double,
    val posM: Double,
    val inClimb: Boolean,
)
data class NextBlock(val grade: Double, val metresUntil: Double)

/** karoo-ext routeElevationPolyline: Google polyline, precision 1, pairs (distance m, elevation m). Malformed -> empty. */
fun decodeElevationPolyline(encoded: String): List<ProfilePoint> {
    val out = ArrayList<ProfilePoint>()
    var i = 0
    var a = 0L
    var b = 0L
    fun next(): Long? {
        var result = 0L
        var shift = 0
        while (true) {
            if (i >= encoded.length || shift > 60) return null
            val c = encoded[i++].code - 63
            if (c < 0 || c > 63) return null
            result = result or ((c and 0x1f).toLong() shl shift)
            shift += 5
            if (c < 0x20) break
        }
        return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
    }
    while (i < encoded.length) {
        val da = next() ?: return emptyList()
        val db = next() ?: return emptyList()
        a += da
        b += db
        out.add(ProfilePoint(a / 10.0, b / 10.0))
    }
    return out
}

/** Reference: for `reversed` routes the profile must be reversed into riding order. */
fun reverseProfile(points: List<ProfilePoint>, routeDistance: Double): List<ProfilePoint> =
    points.map { ProfilePoint(routeDistance - it.distM, it.elevM) }.sortedBy { it.distM }

private fun elevAt(points: List<ProfilePoint>, d: Double): Double {
    if (d <= points.first().distM) return points.first().elevM
    for (k in 1 until points.size) {
        val p = points[k]
        if (d <= p.distM) {
            val q = points[k - 1]
            val run = p.distM - q.distM
            return if (run <= 0) p.elevM else q.elevM + (p.elevM - q.elevM) * (d - q.distM) / run
        }
    }
    return points.last().elevM
}

fun toBlocks(points: List<ProfilePoint>, blockM: Int): List<ProfileBlock> {
    if (points.size < 2 || blockM <= 0) return emptyList()
    val total = points.last().distM
    val out = ArrayList<ProfileBlock>()
    var s = points.first().distM
    while (s < total - 1e-9) {
        val e = minOf(s + blockM, total)
        val es = elevAt(points, s)
        out.add(ProfileBlock(s, e - s, (elevAt(points, e) - es) / (e - s) * 100.0, es))
        s = e
    }
    return out
}

private fun ProfileBlock.clip(from: Double, to: Double): ProfileBlock? {
    val s = maxOf(startM, from)
    val e = minOf(startM + lengthM, to)
    if (e - s <= 1e-9) return null
    return ProfileBlock(s, e - s, grade, elevStartM + grade * (s - startM) / 100.0)
}

fun profileWindow(
    blocks: List<ProfileBlock>,
    climbs: List<ClimbSpan>,
    posM: Double,
    routeDistance: Double,
    showRouteOffClimb: Boolean,
): ProfileWindow? {
    val climb = climbs.firstOrNull { posM >= it.startM && posM <= it.startM + it.lengthM }
    val (from, to, inClimb) = when {
        climb != null -> Triple(climb.startM, climb.startM + climb.lengthM, true)
        // Off a climb: the whole route, so the ridden part shows in grey and the marker moves along it.
        showRouteOffClimb && posM < routeDistance -> Triple(0.0, routeDistance, false)
        else -> return null
    }
    return ProfileWindow(blocks.mapNotNull { it.clip(from, to) }, from, to, posM, inClimb)
}

/** In a climb pass [untilM] = the top: a block starting at or after it is not part of the climb. */
fun nextBlock(blocks: List<ProfileBlock>, posM: Double, untilM: Double = Double.MAX_VALUE): NextBlock? =
    blocks.firstOrNull { it.startM > posM }?.takeIf { it.startM < untilM }?.let { NextBlock(it.grade, it.startM - posM) }

fun averageGradeRemaining(elevToTopM: Double?, distToTopM: Double?): Double? =
    if (elevToTopM == null || distToTopM == null || distToTopM <= 0) null else elevToTopM / distToTopM * 100.0

fun timeToTopSeconds(elevToTopM: Double?, vamMPerH: Double?): Long? =
    if (elevToTopM == null || vamMPerH == null || vamMPerH <= 50 || elevToTopM <= 0) null
    else (elevToTopM / vamMPerH * 3600.0).roundToLong()

/** Redraw key: the view repaints the profile bitmap only when this changes (marker moves by whole pixels). */
data class ProfileFrameKey(
    val windowFromM: Double,
    val windowToM: Double,
    val markerPx: Int,
    val widthPx: Int,
    val heightPx: Int,
    val blockMeters: Int,
    val routeKey: Int,
    val dimmed: Boolean,
)

fun markerPx(window: ProfileWindow, widthPx: Int): Int {
    val span = window.toM - window.fromM
    if (span <= 0) return 0
    return ((window.posM - window.fromM) / span * widthPx).coerceIn(0.0, widthPx.toDouble()).roundToInt()
}

/**
 * Reversed routes: whether Climb.startDistance is in route or riding order is undocumented, so a climb that
 * does not gain over [start, start+length] of the riding-order profile is mirrored (start' = total - start - length).
 */
fun orientClimbs(climbs: List<ClimbSpan>, ridingProfile: List<ProfilePoint>, routeDistance: Double): List<ClimbSpan> {
    if (ridingProfile.size < 2) return climbs
    return climbs.map { c ->
        if (elevAt(ridingProfile, c.startM + c.lengthM) - elevAt(ridingProfile, c.startM) > 0) c
        else ClimbSpan(routeDistance - c.startM - c.lengthM, c.lengthM)
    }
}

/** Sum of the positive gains of the blocks (or their part) after [posM]. */
fun remainingGainM(blocks: List<ProfileBlock>, posM: Double): Double = blocks.sumOf { b ->
    val s = maxOf(b.startM, posM)
    val e = b.startM + b.lengthM
    if (e <= s || b.grade <= 0) 0.0 else b.grade * (e - s) / 100.0
}

/** m:ss under an hour, h:mm:ss above. */
fun formatDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val ss = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, ss) else "%d:%02d".format(m, ss)
}

/** Overlay texts; "--" for anything missing, never 0. */
data class ClimbOverlay(
    val grade: String, val vam: String, val next: String, val avg: String, val summary: String,
    /** Summary split for labelled rows: distance, elevation and time (time empty off a climb). */
    val dist: String = "", val elev: String = "", val time: String = "",
)

private const val M_TO_FT = 3.2808399

fun climbOverlay(
    gradePct: Double?,
    vamMh: Double?,
    next: NextBlock?,
    inClimb: Boolean,
    distToTopM: Double?,
    elevToTopM: Double?,
    remainDistM: Double?,
    remainGainM: Double?,
    imperial: Boolean,
): ClimbOverlay {
    fun ok(v: Double?) = v?.takeIf { it.isFinite() }
    fun dist(m: Double?) = ok(m)?.let {
        if (imperial) "%.1f mi".format(java.util.Locale.US, it / 1609.345) else "%.1f km".format(java.util.Locale.US, it / 1000.0)
    } ?: "--"
    fun elev(m: Double?) = ok(m)?.let { if (imperial) "${(it * M_TO_FT).roundToInt()} ft" else "${it.roundToInt()} m" } ?: "--"
    fun pct(p: Double?) = ok(p)?.let { "%.1f%%".format(java.util.Locale.US, it) } ?: "--"
    val grade = pct(gradePct)
    val vam = ok(vamMh)?.let { if (imperial) "${(it * M_TO_FT).roundToInt()} ft/h" else "${it.roundToInt()} m/h" } ?: "--"
    val nextText = next?.let { "${it.grade.roundToInt()}% · ${elev(it.metresUntil)}" } ?: "--"
    return if (inClimb) {
        val time = timeToTopSeconds(ok(elevToTopM), ok(vamMh))?.let(::formatDuration) ?: "--"
        ClimbOverlay(grade, vam, nextText, "Ø " + pct(averageGradeRemaining(ok(elevToTopM), ok(distToTopM))),
            "${dist(distToTopM)} · ${elev(elevToTopM)} · $time", dist(distToTopM), elev(elevToTopM), time)
    } else {
        ClimbOverlay(grade, vam, nextText, "", "${dist(remainDistM)} · ${elev(remainGainM)}", dist(remainDistM), elev(remainGainM))
    }
}

/** Distance to destination usable as a position: not rejoining, present and > 0 (0 means "not computed yet"). */
fun isTrustedRemaining(rejoining: Boolean, remainingM: Double?): Boolean =
    !rejoining && remainingM != null && remainingM > 0.0

/**
 * Consecutive blocks merged until each is at least [minLenM] long; grade = rise over run of the merged span,
 * so start and end elevations are kept.
 */
fun mergeBlocks(blocks: List<ProfileBlock>, minLenM: Double): List<ProfileBlock> {
    if (blocks.size < 2 || blocks.all { it.lengthM >= minLenM }) return blocks
    val out = ArrayList<ProfileBlock>()
    var first: ProfileBlock? = null
    var len = 0.0
    var rise = 0.0
    for (b in blocks) {
        if (first == null) { first = b; len = 0.0; rise = 0.0 }
        len += b.lengthM
        rise += b.grade * b.lengthM / 100.0
        if (len >= minLenM) {
            out += ProfileBlock(first.startM, len, rise / len * 100.0, first.elevStartM)
            first = null
        }
    }
    first?.let { if (len > 0) out += ProfileBlock(it.startM, len, rise / len * 100.0, it.elevStartM) }
    return out
}

/**
 * Climbs found in the route profile, for when the Karoo does not flag one (it only lists climbs above its
 * own size threshold). A climb is a run of blocks at >= [minGrade] %, joining runs split by up to [maxGapM]
 * of easier road, kept when it is >= [minLenM] long, gains >= [minGainM] and averages >= [minAvg] %.
 */
fun detectClimbs(
    blocks: List<ProfileBlock>, minGrade: Double = 2.0, maxGapM: Double = 200.0,
    minLenM: Double = 500.0, minGainM: Double = 30.0, minAvg: Double = 3.0,
): List<ClimbSpan> {
    val runs = ArrayList<Pair<Double, Double>>() // start, end
    for (b in blocks) {
        if (b.grade < minGrade) continue
        val end = b.startM + b.lengthM
        val last = runs.lastOrNull()
        if (last != null && b.startM - last.second <= maxGapM) runs[runs.lastIndex] = last.first to end
        else runs += b.startM to end
    }
    return runs.mapNotNull { (s, e) ->
        val gain = gainBetween(blocks, s, e)
        val len = e - s
        if (len >= minLenM && gain >= minGainM && gain / len * 100.0 >= minAvg) ClimbSpan(s, len) else null
    }
}

/** Karoo climbs plus detected ones that do not overlap any of them. */
fun withDetectedClimbs(karoo: List<ClimbSpan>, detected: List<ClimbSpan>): List<ClimbSpan> =
    karoo + detected.filter { d -> karoo.none { k -> d.startM < k.startM + k.lengthM && k.startM < d.startM + d.lengthM } }

/** Net elevation change of the blocks (or their parts) between [fromM] and [toM]. */
fun gainBetween(blocks: List<ProfileBlock>, fromM: Double, toM: Double): Double = blocks.sumOf { b ->
    val s = maxOf(b.startM, fromM)
    val e = minOf(b.startM + b.lengthM, toM)
    if (e <= s) 0.0 else b.grade * (e - s) / 100.0
}

/**
 * The climb the rider is on. The Karoo's own "distance to top" (> 0 only on a climb, what KClimb uses) wins:
 * its top is pos + [distToTopM], its start comes from a listed climb that holds that top, else from walking
 * back from [posM] over uphill blocks. Without it, a listed or detected climb holding [posM].
 */
fun currentClimb(climbs: List<ClimbSpan>, blocks: List<ProfileBlock>, posM: Double, distToTopM: Double?): ClimbSpan? {
    if (distToTopM != null && distToTopM > 0) {
        // Rounded to 50 m so the window (and the bitmap) does not change on every tick.
        val top = kotlin.math.round((posM + distToTopM) / 50.0) * 50.0
        climbs.firstOrNull { top >= it.startM && top <= it.startM + it.lengthM + 50.0 }?.let { c ->
            val start = minOf(c.startM, posM)
            return ClimbSpan(start, maxOf(c.startM + c.lengthM, top) - start)
        }
        var start = posM
        for (b in blocks.asReversed()) {
            if (b.startM >= posM) continue
            if (b.grade < 1.0 && posM - (b.startM + b.lengthM) > 0) break
            start = b.startM
        }
        return ClimbSpan(start, top - start)
    }
    return climbs.firstOrNull { posM >= it.startM && posM <= it.startM + it.lengthM }
}

/** Route grade (%) of the block holding [posM]; null outside the route. */
fun gradeAt(blocks: List<ProfileBlock>, posM: Double): Double? =
    blocks.firstOrNull { posM >= it.startM && posM < it.startM + it.lengthM }?.grade

/** Section length for a climb of [spanM]: about 10 sections, whole hundreds of metres, never under [blockM]. */
fun climbSectionM(spanM: Double, blockM: Double = 100.0): Double =
    maxOf(blockM, kotlin.math.ceil(spanM / 10.0 / 100.0) * 100.0)

/**
 * Moving window on a climb, as the Karoo's climb panel: up to [maxLenM] (the whole climb if shorter), a
 * quarter behind the rider and the rest ahead, kept inside the climb; snapped to 50 m so it redraws in steps.
 */
fun climbWindow(blocks: List<ProfileBlock>, climb: ClimbSpan, posM: Double, maxLenM: Double = 2000.0): ProfileWindow {
    val top = climb.startM + climb.lengthM
    val len = minOf(maxLenM, climb.lengthM)
    var from = kotlin.math.floor((posM - len * 0.25) / 50.0) * 50.0
    from = from.coerceIn(climb.startM, maxOf(climb.startM, top - len))
    val to = minOf(top, from + len)
    return ProfileWindow(blocks.mapNotNull { it.clip(from, to) }, from, to, posM, true)
}

/** Grades (%) of the next [count] sections of [sectionM] from [posM], stopping at [untilM]. */
fun sectionsAhead(blocks: List<ProfileBlock>, posM: Double, untilM: Double, sectionM: Double, count: Int = 5): List<Double> {
    val out = ArrayList<Double>()
    var s = posM
    while (out.size < count && s < untilM - 1.0) {
        val e = minOf(untilM, s + sectionM)
        out += gainBetween(blocks, s, e) / (e - s) * 100.0
        s = e
    }
    return out
}
