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
    /** Stretches drawn as ridden; null = everything behind [posM]. */
    val ridden: List<Pair<Double, Double>>? = null,
    /** false = the rider's place is not known: no marker. */
    val marker: Boolean = true,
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

/** Index of the point that ends the segment holding [d], looking from [from]; points.size past the end. */
private fun segmentEnd(points: List<ProfilePoint>, d: Double, from: Int = 1): Int {
    var k = from
    while (k < points.size && d > points[k].distM) k++
    return k
}

private fun elevAt(points: List<ProfilePoint>, d: Double, k: Int = segmentEnd(points, d)): Double {
    if (d <= points.first().distM) return points.first().elevM
    if (k >= points.size) return points.last().elevM
    val p = points[k]
    val q = points[k - 1]
    val run = p.distM - q.distM
    return if (run <= 0) p.elevM else q.elevM + (p.elevM - q.elevM) * (d - q.distM) / run
}

fun toBlocks(points: List<ProfilePoint>, blockM: Int): List<ProfileBlock> {
    if (points.size < 2 || blockM <= 0) return emptyList()
    val total = points.last().distM
    val out = ArrayList<ProfileBlock>()
    var s = points.first().distM
    var es = points.first().elevM
    var k = 1 // only moves forward: a long route has thousands of points and this runs on the fields' shared lane
    while (s < total - 1e-9) {
        val e = minOf(s + blockM, total)
        k = segmentEnd(points, e, k)
        val ee = elevAt(points, e, k)
        out.add(ProfileBlock(s, e - s, (ee - es) / (e - s) * 100.0, es))
        s = e
        es = ee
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
    val inClimb: Boolean = false,
    val marker: Boolean = true,
    /** Edges of the ridden stretches seen in the window, in pixels; null = not known, all behind is drawn as ridden. */
    val riddenPx: List<Int>? = null,
)

fun riddenPx(window: ProfileWindow, widthPx: Int): List<Int>? =
    window.ridden?.filter { it.second > window.fromM && it.first < window.toM }
        ?.flatMap { listOf(it.first, it.second) }?.map { markerPx(window.copy(posM = it), widthPx) }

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

/**
 * Since when the rider has been off the route with a way back from the Karoo ([off]): kept while that lasts on the
 * same [route], null once back. Held by the field, not by a view: a carousel starts its views again on every switch.
 */
fun <R> offRouteSince(prev: Pair<R, Long>?, route: R, off: Boolean, nowMs: Long): Pair<R, Long>? =
    if (!off) null else prev?.takeIf { it.first == route } ?: (route to nowMs)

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
 * The climb whose top is ahead while the Karoo leads the rider back to the route. Its distances then run along
 * that way back, so none is a position; but the one to the finish and the one to the top both include the detour,
 * and their difference places the top on the route. null = no such climb on the route.
 * [joinM], if known, is where the way back meets the route: a top before it is a climb of the way back, and what
 * the climb has before it is not going to be ridden.
 */
fun rejoinClimb(climbs: List<ClimbSpan>, routeDistanceM: Double, remainingM: Double?, distToTopM: Double?, joinM: Double? = null): ClimbSpan? {
    if (remainingM == null || remainingM <= 0 || distToTopM == null || distToTopM <= 0) return null
    val top = minOf(routeDistanceM, routeDistanceM - (remainingM - distToTopM)) // the two streams are not in step
    if (joinM != null && top <= joinM) return null
    val c = climbs.firstOrNull { top >= it.startM && top <= it.startM + it.lengthM + 50.0 } ?: return null
    val start = maxOf(c.startM, joinM ?: 0.0)
    return ClimbSpan(start, c.startM + c.lengthM - start).takeIf { it.lengthM > 0 }
}

/** The whole [climb], without the rider: where on it they are is not known. */
fun wholeClimbWindow(blocks: List<ProfileBlock>, climb: ClimbSpan): ProfileWindow {
    val to = climb.startM + climb.lengthM
    return ProfileWindow(blocks.mapNotNull { it.clip(climb.startM, to) }, climb.startM, to, climb.startM, true, marker = false)
}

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
 * of easier road (up to [maxStepM] if that road still climbs, >= [stepGrade] %: a stepped climb is one climb),
 * kept when it is >= [minLenM] long, gains >= [minGainM] and averages >= [minAvg] %.
 * 3 % is a false flat: left out of the runs too, or it would dilute the average of the climb after it.
 * [minAvg] is 4.5 and not 5 because the noise of the profile hid a third of the real 5 % climbs.
 */
fun detectClimbs(
    blocks: List<ProfileBlock>, minGrade: Double = 4.0, maxGapM: Double = 200.0,
    minLenM: Double = 500.0, minGainM: Double = 30.0, minAvg: Double = 4.5,
    maxStepM: Double = 400.0, stepGrade: Double = 2.0,
): List<ClimbSpan> {
    val runs = ArrayList<Pair<Double, Double>>() // start, end
    val eps = 1.0 // reversed routes give fractional distances: 200.00000000000003 is still 200
    fun joins(from: Double, to: Double): Boolean {
        val gap = to - from
        return gap <= maxGapM + eps || (gap <= maxStepM + eps && gainBetween(blocks, from, to) / gap * 100.0 >= stepGrade)
    }
    for (b in blocks) {
        if (b.grade < minGrade) continue
        val end = b.startM + b.lengthM
        val last = runs.lastOrNull()
        if (last != null && joins(last.second, b.startM)) runs[runs.lastIndex] = last.first to end
        else runs += b.startM to end
    }
    return runs.mapNotNull { (s, e) ->
        val gain = gainBetween(blocks, s, e)
        val len = e - s
        if (len >= minLenM - eps && gain >= minGainM && gain / len * 100.0 >= minAvg) ClimbSpan(s, len) else null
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
 * the climb is the listed one that holds the top (pos + [distToTopM]), else it is found by walking back from
 * [posM] over uphill blocks. Without it, a listed or detected climb holding [posM].
 * Position not known yet (no GPS): no climb, or a route that starts uphill would look like being on it.
 */
fun currentClimb(climbs: List<ClimbSpan>, blocks: List<ProfileBlock>, posM: Double?, distToTopM: Double?): ClimbSpan? {
    if (posM == null) return null
    if (distToTopM != null && distToTopM > 0) {
        // Rounded to 50 m so the window (and the bitmap) does not change on every tick.
        val top = kotlin.math.round((posM + distToTopM) / 50.0) * 50.0
        climbs.firstOrNull { top >= it.startM && top <= it.startM + it.lengthM + 50.0 }?.let { c ->
            val start = minOf(c.startM, posM)
            // Its own end, not the live top: both streams are not in step and the graph jumped between the two.
            return ClimbSpan(start, maxOf(c.startM + c.lengthM, posM) - start)
        }
        var start: Double = posM
        var easy = 0
        for (b in blocks.asReversed()) {
            if (b.startM >= posM) continue
            // One easy block (a landing, the crest) does not start the climb again.
            if (b.grade < 1.0 && posM - (b.startM + b.lengthM) > 0) { if (++easy > 1) break else continue }
            easy = 0
            start = b.startM
        }
        return ClimbSpan(start, maxOf(top - start, 50.0))
    }
    return climbs.firstOrNull { posM >= it.startM && posM <= it.startM + it.lengthM }
}

/** Route grade (%) of the block holding [posM]; null outside the route. */
fun gradeAt(blocks: List<ProfileBlock>, posM: Double): Double? =
    blocks.firstOrNull { posM >= it.startM && posM < it.startM + it.lengthM }?.grade

/** Sections across the graph: as many as leave room for a grade that can be read while riding. */
fun climbSectionCount(widthPx: Int): Int = (widthPx / 44).coerceIn(4, 8)

/** Section length for a climb window of [spanM]: one block, so its number always means the same; longer (whole blocks) only if [count] do not cover it. */
fun climbSectionM(spanM: Double, blockM: Double, count: Int): Double =
    maxOf(blockM, kotlin.math.ceil(spanM / count / blockM - 1e-6) * blockM)

/**
 * Moving window on a climb, as the Karoo's climb panel: [count] sections of [sectionM] (the whole climb if it fits),
 * starting with the one the rider is in, or the one before for its first quarter so the marker is never cut. It moves
 * by whole sections: only the foot and the top of the climb can cut one.
 */
fun climbWindow(blocks: List<ProfileBlock>, climb: ClimbSpan, posM: Double, sectionM: Double, count: Int): ProfileWindow {
    val top = climb.startM + climb.lengthM
    val len = sectionM * count
    var from = climb.startM
    var to = top
    if (climb.lengthM > len) {
        val last = kotlin.math.ceil((top - len) / sectionM - 1e-6) * sectionM
        val grid = minOf(kotlin.math.floor((maxOf(posM, climb.startM) - sectionM / 4) / sectionM) * sectionM, last)
        from = maxOf(climb.startM, grid)
        to = minOf(top, kotlin.math.floor(from / sectionM + 1e-6) * sectionM + len)
    }
    return ProfileWindow(blocks.mapNotNull { it.clip(from, to) }, from, to, posM, true)
}

/**
 * The window cut into sections of [sectionM], counted from the route start so they stay on the same piece of
 * road while the window moves; the first and last may be shorter.
 */
fun climbSections(window: ProfileWindow, sectionM: Double): List<ProfileBlock> {
    val out = ArrayList<ProfileBlock>()
    var s = window.fromM
    while (s < window.toM - 1e-6) {
        val e = minOf(window.toM, (kotlin.math.floor(s / sectionM + 1e-9) + 1) * sectionM)
        out += ProfileBlock(s, e - s, gainBetween(window.blocks, s, e) / (e - s) * 100.0, elevationAt(window.blocks, s))
        s = e
    }
    return out
}

/** Elevation at [d]; outside the blocks, that of the nearest end. */
fun elevationAt(blocks: List<ProfileBlock>, d: Double): Double {
    val b = blocks.firstOrNull { d <= it.startM + it.lengthM } ?: blocks.last()
    return b.elevStartM + b.grade * (d - b.startM).coerceIn(0.0, b.lengthM) / 100.0
}

/**
 * The field's bitmap in pixels: header row, graph, and metric strip (0 when the slot is small). [radarW]: left edge
 * that the Karoo's radar lane covers.
 */
data class ClimbLayout(val width: Int, val height: Int, val headerH: Int, val stripH: Int, val radarW: Int)

fun climbLayout(slotW: Int, slotH: Int): ClimbLayout {
    val scale = bitmapScale(slotW, slotH)
    val strip = if (slotH < 140) 0.0 else (slotH * 0.25).coerceAtMost(90.0)
    val header = ((slotH - strip) * (if (strip == 0.0) 0.46 else 0.36)).coerceAtMost(90.0)
    return ClimbLayout((slotW * scale).toInt(), (slotH * scale).toInt(), (header * scale).roundToInt(), (strip * scale).roundToInt(), (radarPx(slotW) * scale).roundToInt())
}
