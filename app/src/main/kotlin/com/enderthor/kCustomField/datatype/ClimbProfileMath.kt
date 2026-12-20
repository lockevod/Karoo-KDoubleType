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
        showRouteOffClimb && posM < routeDistance -> Triple(posM, routeDistance, false)
        else -> return null
    }
    return ProfileWindow(blocks.mapNotNull { it.clip(from, to) }, from, to, posM, inClimb)
}

fun nextBlock(blocks: List<ProfileBlock>, posM: Double): NextBlock? =
    blocks.firstOrNull { it.startM > posM }?.let { NextBlock(it.grade, it.startM - posM) }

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
