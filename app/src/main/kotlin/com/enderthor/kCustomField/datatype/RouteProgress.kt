package com.enderthor.kCustomField.datatype

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Google polyline (precision 5) as [lat, lng] pairs; a truncated or malformed end is dropped. */
fun decodeRoutePolyline(encoded: String): List<DoubleArray> {
    val out = ArrayList<DoubleArray>()
    var i = 0
    fun next(): Int? {
        var result = 0
        var shift = 0
        while (i < encoded.length && shift < 32) {
            val c = encoded[i++].code - 63
            result = result or ((c and 0x1f) shl shift)
            shift += 5
            if (c < 0x20) return if (result and 1 != 0) (result shr 1).inv() else result shr 1
        }
        return null
    }
    var lat = 0
    var lng = 0
    while (i < encoded.length) {
        lat += next() ?: break
        lng += next() ?: break
        out += doubleArrayOf(lat / 1e5, lng / 1e5)
    }
    return out
}

/** The route's line in riding order. Distances are scaled to [routeDistanceM], the Karoo's own length of it. */
class RoutePath(private val points: List<DoubleArray>, val routeDistanceM: Double) {
    private val n = points.size - 1
    private val along = DoubleArray(points.size)
    private val bearing = DoubleArray(maxOf(n, 0))

    init {
        for (i in 0 until n) {
            val (dx, dy) = metres(points[i], points[i + 1])
            along[i + 1] = along[i] + groundM(points[i], points[i + 1])
            bearing[i] = Math.toDegrees(atan2(dx, dy))
        }
        val scale = if (n > 0 && along[n] > 0) routeDistanceM / along[n] else 1.0
        for (i in along.indices) along[i] *= scale
    }

    /**
     * Closest point of the line at most [MAX_OFF_M] away whose foot lies in [fromM]..[toM]; with a [heading],
     * only on stretches ridden in that direction. The foot is clipped to the window: an unclipped one can be on
     * the other pass of a road the route rides twice.
     */
    fun near(lat: Double, lng: Double, heading: Double?, fromM: Double, toM: Double): Double? {
        var best: Double? = null
        var bestOff = MAX_OFF_M
        candidates(lat, lng, heading, fromM, toM) { at, off -> if (off <= bestOff) { best = at; bestOff = off } }
        return best
    }

    /** As [near] over the whole route, but null when the route passes there more than once: it never guesses. */
    fun nearUnambiguous(lat: Double, lng: Double, heading: Double): Double? {
        var best: Double? = null
        var bestOff = MAX_OFF_M
        val all = ArrayList<Double>()
        candidates(lat, lng, heading, 0.0, routeDistanceM) { at, off -> all += at; if (off <= bestOff) { best = at; bestOff = off } }
        if (all.isEmpty()) return null
        val sorted = all.sorted()
        val twice = sorted.zipWithNext().any { (a, b) -> b - a > PASS_GAP_M }
        return best.takeIf { !twice && sorted.last() - sorted.first() <= PASS_SPAN_M }
    }

    /** Every pass of the route by this point, in any direction. */
    fun passes(lat: Double, lng: Double): List<Double> {
        val all = ArrayList<Pair<Double, Double>>()
        candidates(lat, lng, null, 0.0, routeDistanceM) { at, off -> all += at to off }
        val passes = ArrayList<MutableList<Pair<Double, Double>>>()
        for (c in all.sortedBy { it.first }) {
            if (passes.isEmpty() || c.first - passes.last().last().first > PASS_GAP_M) passes += mutableListOf(c) else passes.last() += c
        }
        return passes.map { p -> p.minBy { it.second }.first }
    }

    /** It ends where it starts. */
    val closed: Boolean get() = n > 0 && groundM(points.first(), points.last()) < 500

    private inline fun candidates(lat: Double, lng: Double, heading: Double?, fromM: Double, toM: Double, found: (Double, Double) -> Unit) {
        if (n < 1) return
        val p = doubleArrayOf(lat, lng)
        var i = along.binarySearch(fromM).let { if (it >= 0) it else -it - 2 }.coerceIn(0, n - 1)
        while (i > 0 && along[i] >= fromM) i-- // repeated points share a distance
        while (i < n && along[i] <= toM) {
            val k = i++
            val len = along[k + 1] - along[k]
            if (len <= 0 || along[k + 1] < fromM) continue
            if (heading != null && abs(((heading - bearing[k]) % 360 + 540) % 360 - 180) > HEADING_TOL) continue
            val (bx, by) = metres(points[k], points[k + 1])
            val (px, py) = metres(points[k], p)
            val lo = ((fromM - along[k]) / len).coerceIn(0.0, 1.0)
            val hi = ((toM - along[k]) / len).coerceIn(0.0, 1.0)
            val t = ((px * bx + py * by) / (bx * bx + by * by)).coerceIn(lo, hi)
            val off = hypot(px - t * bx, py - t * by)
            if (off <= MAX_OFF_M) found(along[k] + t * len, off)
        }
    }

    companion object {
        fun lengthM(points: List<DoubleArray>): Double = points.zipWithNext().sumOf { (a, b) -> groundM(a, b) }

        private const val MAX_OFF_M = 40.0
        private const val HEADING_TOL = 45.0
        private const val PASS_GAP_M = 75.0
        private const val PASS_SPAN_M = 200.0
        private const val M_PER_DEG = 6_371_000.0 * PI / 180

        /** East and north metres from [a] to [b] on a local plane. */
        private fun metres(a: DoubleArray, b: DoubleArray): Pair<Double, Double> =
            (b[1] - a[1]) * M_PER_DEG * cos(Math.toRadians(a[0])) to (b[0] - a[0]) * M_PER_DEG

        private fun groundM(a: DoubleArray, b: DoubleArray): Double {
            val dLat = Math.toRadians(b[0] - a[0]) / 2
            val dLng = Math.toRadians(b[1] - a[1]) / 2
            val h = sin(dLat) * sin(dLat) + cos(Math.toRadians(a[0])) * cos(Math.toRadians(b[0])) * sin(dLng) * sin(dLng)
            return 2 * 6_371_000.0 * asin(sqrt(h.coerceAtMost(1.0)))
        }
    }
}

/** Where the way back the Karoo proposes ([points]) meets the route. */
class WayBack(points: List<DoubleArray>, private val path: RoutePath) {
    private val lengthM = RoutePath.lengthM(points)
    private val way = RoutePath(points, lengthM)
    private val passes = points.lastOrNull()?.let { path.passes(it[0], it[1]) } ?: emptyList()

    /**
     * null = unknown. Where the route passes more than once, the Karoo's distance to the finish tells which: it is
     * what is left of the way back plus the route from there.
     */
    fun joinM(lat: Double, lng: Double, remainingM: Double?): Double? {
        if (passes.size < 2) return passes.firstOrNull()
        if (remainingM == null || remainingM <= 0) return null
        val join = path.routeDistanceM - remainingM + lengthM - (way.near(lat, lng, null, 0.0, lengthM) ?: 0.0)
        val (a, b) = passes.sortedBy { abs(it - join) }
        return a.takeIf { abs(b - join) - abs(a - join) > 200 }
    }
}

/** What a restart of the extension mid-ride must not lose. */
@Serializable
data class SavedProgress(
    val posM: Double, val odoAtPos: Double, val lastOdo: Double, val baseOdoM: Double, val misses: Int, val ridden: List<Pair<Double, Double>>,
    val approach: Boolean = false,
)

/**
 * Where the rider is on the route and which parts of it were really ridden, from GPS (the engine of KGhost).
 * The Karoo's own position can lock onto the wrong pass of a road the route rides twice, and jumps ahead when
 * the rider takes a shortcut. Here the search stays around the last good position; after a while off the line it
 * looks at the whole route, and only accepts a place without doubt (or, failing that, the Karoo's, if on the line).
 *
 * [baseOdoM]: ride distance when the route was loaded; 0 when it was already loaded.
 */
class RouteProgress(private val path: RoutePath, private var baseOdoM: Double = 0.0, saved: SavedProgress? = null) {
    var posM: Double? = null
        private set
    var onLine = false
        private set

    /** Off the line for a while, not just a bad fix. */
    val lost get() = misses >= LOST_FIXES

    /** Ridden stretches (from, to), ascending, not overlapping. */
    var ridden: List<Pair<Double, Double>> = emptyList()
        private set

    private var odoAtPos = 0.0
    private var lastOdo = 0.0
    private var misses = 0

    /** On the last kilometres of a loop without having ridden what comes before: on the way to its start. Nothing counts yet. */
    private var approach = false
    private var candidate: Pair<Double, Double>? = null
    private var candidateSeenOdo = 0.0
    /** Longest stretch without any fix since the last position: a gap, still valid if the first fix after it is bad. */
    private var blind = 0.0

    init {
        saved?.let { posM = it.posM; odoAtPos = it.odoAtPos; lastOdo = it.lastOdo; baseOdoM = it.baseOdoM; misses = it.misses; ridden = it.ridden; approach = it.approach }
    }

    fun save(): SavedProgress? = posM?.let { SavedProgress(it, odoAtPos, lastOdo, baseOdoM, misses, ridden, approach) }

    fun onFix(lat: Double, lng: Double, heading: Double?, odoM: Double, karooPosM: Double?) {
        if (odoM < lastOdo - 100) { // another ride
            posM = null; ridden = emptyList(); baseOdoM = 0.0; misses = 0; candidate = null; approach = false
        }
        val moving = odoM - lastOdo > 0.5
        blind = maxOf(if (misses == 0) 0.0 else blind, odoM - lastOdo)
        lastOdo = odoM
        val dir = heading?.takeIf { moving && it.isFinite() } // standing still the bearing is noise
        val base = posM
        // Ridden since the last position. Without fixes in between (GPS gap, restart) all of it may be on the route.
        val gap = (odoM - odoAtPos).coerceAtLeast(0.0).let { if (misses == 0) it else it.coerceAtMost(400.0 + blind) }
        val slack = gap * 0.05
        val near = if (base != null) {
            val reach = base + gap
            // First where the ridden metres lead, even if another pass is closer; then further on; back last
            // (at a turning point both ways are equally close).
            path.near(lat, lng, dir, maxOf(base - 20, reach - 60 - slack), reach + 60 + slack)
                ?: path.near(lat, lng, dir, base - 20, reach + FORWARD_M) ?: path.near(lat, lng, dir, base - BACK_M, reach + FORWARD_M)
        } else {
            // Not further than what was ridden: a loop starts and ends at the same place.
            (odoM - baseOdoM).takeIf { it < 1000 }?.let { path.near(lat, lng, dir, 0.0, it.coerceAtLeast(0.0) + FORWARD_M) }
        }
        val wasLost = lost
        if (near != null) place(near, odoM) {
            val advance = near - (base ?: 0.0)
            if (!approach) when {
                // As far along the route as ridden: more is a jump, less a detour.
                base == null || (advance >= 0 && abs(advance - if (wasLost) 0.0 else gap) <= slack + SKIP_M) -> cover(base ?: 0.0, near)
                advance > 0 || advance < -BACK_M -> cover(near, near) // jumped, or back from a detour: not ridden in between
            }
        } else {
            onLine = false
            if (!moving) return
            val c = if (base == null || misses + 1 >= LOST_FIXES) anywhere(lat, lng, dir, karooPosM) else null
            if (base != null || c == null) misses++
            val (start, startOdo) = confirm(c, odoM) ?: return
            place(c!!, odoM) {
                val wasApproach = approach
                approach = ridden.isEmpty() && path.closed && start > path.routeDistanceM * 0.75 && startOdo - baseOdoM < start / 2
                // Never seen off the line and as far as the ride: we started late, the rider did not skip it.
                val sinceStart = base == null && !wasLost && abs(start - (startOdo - baseOdoM)) <= FORWARD_M + start * 0.05
                if (!approach) cover(if (sinceStart || (wasApproach && start < FORWARD_M)) 0.0 else start, c)
            }
        }
    }

    private inline fun place(at: Double, odoM: Double, paint: () -> Unit) {
        paint()
        posM = at
        odoAtPos = odoM
        onLine = true
        misses = 0
        candidate = null
    }

    /** Where and when it began, once a place found in the whole route has moved with the rider for [CONFIRM_M]: a road that only crosses the route does not. */
    private fun confirm(at: Double?, odoM: Double): Pair<Double, Double>? {
        if (at == null) {
            if (odoM - candidateSeenOdo > 50) candidate = null // left the route; one bad fix does not discard it
            return null
        }
        candidateSeenOdo = odoM
        val first = candidate
        if (first == null || abs((at - first.first) - (odoM - first.second)) > 50) {
            candidate = at to odoM
            return null
        }
        return first.takeIf { odoM - it.second >= CONFIRM_M }
    }

    private fun anywhere(lat: Double, lng: Double, dir: Double?, karooPosM: Double?): Double? =
        dir?.let { path.nearUnambiguous(lat, lng, it) }
            ?: karooPosM?.let { path.near(lat, lng, dir, it - KAROO_M, it + KAROO_M) }

    private fun cover(from: Double, to: Double) {
        var lo = from
        var hi = to
        val apart = ridden.filter { (a, b) ->
            if (b < from || a > to) b > a // drops points nobody went on from
            else { lo = minOf(lo, a); hi = maxOf(hi, b); false }
        }
        ridden = (apart + (lo to hi)).sortedBy { it.first }
    }

    private companion object {
        const val FORWARD_M = 300.0
        const val BACK_M = 120.0
        const val SKIP_M = 100.0
        const val KAROO_M = 150.0
        const val LOST_FIXES = 5
        const val CONFIRM_M = 200.0
    }
}

/** For drawing only: [ridden] with the skipped parts that ended [LEFT_BEHIND_M] or more before [posM] filled in. */
fun leftBehind(ridden: List<Pair<Double, Double>>, posM: Double): List<Pair<Double, Double>> {
    val i = ridden.indexOfLast { it.first <= posM - LEFT_BEHIND_M }
    return if (i < 0) ridden else listOf(0.0 to ridden[i].second) + ridden.drop(i + 1)
}

private const val LEFT_BEHIND_M = 1000.0

/** [fromM]..[toM] cut at the edges of [ridden]: (from, to, was it ridden). */
fun splitRidden(fromM: Double, toM: Double, ridden: List<Pair<Double, Double>>): List<Triple<Double, Double, Boolean>> {
    val out = ArrayList<Triple<Double, Double, Boolean>>()
    var at = fromM
    for ((a, b) in ridden) {
        val s = maxOf(a, at)
        val e = minOf(b, toM)
        if (e <= s) continue
        if (s > at) out += Triple(at, s, false)
        out += Triple(s, e, true)
        at = e
    }
    if (at < toM) out += Triple(at, toM, false)
    return out
}
