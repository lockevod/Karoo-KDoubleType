package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProgressTest {
    private val deg = 6_371_000.0 * Math.PI / 180 // metres per degree at the equator

    private fun pt(x: Double, y: Double) = doubleArrayOf(y / deg, x / deg)
    private fun path(total: Double, vararg xy: Pair<Double, Double>) = RoutePath(xy.map { pt(it.first, it.second) }, total)
    private fun RouteProgress.at(x: Double, y: Double, hdg: Double?, odo: Double, karoo: Double? = null) =
        pt(x, y).let { onFix(it[0], it[1], hdg, odo, karoo) }

    /** 10 km east, 200 m north, 10 km back west. */
    private val uShape = path(20200.0, 0.0 to 0.0, 10000.0 to 0.0, 10000.0 to 200.0, 0.0 to 200.0)

    @Test fun decodesTheReferencePolyline() {
        val p = decodeRoutePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(listOf(38.5, -120.2, 40.7, -120.95, 43.252, -126.453), p.flatMap { it.toList() })
        assertEquals(2, decodeRoutePolyline("_p~iF~ps|U_ulLnnqC_mqN").size)
    }

    @Test fun followsTheRiderAndKeepsWhatWasRidden() {
        val r = RouteProgress(uShape)
        for (d in 0..3000 step 10) r.at(d.toDouble(), 5.0, 90.0, d.toDouble())
        assertEquals(3000.0, r.posM!!, 1.0)
        assertEquals(1, r.ridden.size)
        assertEquals(0.0, r.ridden[0].first, 0.0)
        assertEquals(3000.0, r.ridden[0].second, 1.0)
    }

    @Test fun aShortcutLeavesTheSkippedPartUnridden() {
        val r = RouteProgress(uShape)
        for (d in 0..1000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        // Across to the way back, then west: 18 km of route skipped.
        for (i in 1..20) r.at(1000.0, i * 10.0, 0.0, 1000.0 + i * 10)
        for (i in 1..30) r.at(1000.0 - i * 10, 200.0, 270.0, 1200.0 + i * 10)
        assertTrue(r.onLine)
        assertEquals(19500.0, r.posM!!, 2.0)
        assertEquals(2, r.ridden.size)
        assertEquals(1000.0, r.ridden[0].second, 60.0)
        assertTrue(r.ridden[1].first > 19200.0)
    }

    @Test fun outAndBackDoesNotJumpToTheReturnLeg() {
        val r = RouteProgress(path(10000.0, 0.0 to 0.0, 5000.0 to 0.0, 0.0 to 0.0))
        // At the start the return leg is just as close, and the Karoo may be on it.
        r.at(100.0, 0.0, null, 100.0, 9900.0)
        assertEquals(100.0, r.posM!!, 1.0)
        for (d in 110..4990 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        for (d in 4990 downTo 4000 step 10) r.at(d.toDouble(), 0.0, 270.0, 10000.0 - d)
        assertEquals(6000.0, r.posM!!, 2.0)
        assertEquals(1, r.ridden.size)
    }

    @Test fun offTheLineTheLastPositionIsHeld() {
        val r = RouteProgress(uShape)
        for (d in 0..500 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        for (i in 1..50) r.at(500.0, -10.0 * i, 180.0, 500.0 + i * 10)
        assertFalse(r.onLine)
        assertEquals(500.0, r.posM!!, 40.0)
    }

    @Test fun aDetourLongerThanTheSkippedPartDoesNotCountAsRidingIt() {
        val r = RouteProgress(uShape)
        for (d in 0..1000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        var odo = 1000.0
        for (y in 10..200 step 10) { odo += 10; r.at(1000.0, -y.toDouble(), 180.0, odo) }
        for (x in 1010..2000 step 10) { odo += 10; r.at(x.toDouble(), -200.0, 90.0, odo) }
        for (y in 190 downTo 0 step 10) { odo += 10; r.at(2000.0, -y.toDouble(), 0.0, odo) }
        for (x in 2010..2300 step 10) { odo += 10; r.at(x.toDouble(), 0.0, 90.0, odo) }
        assertEquals(2300.0, r.posM!!, 1.0)
        assertEquals(2, r.ridden.size)
        assertEquals(1000.0, r.ridden[0].second, 60.0)
        assertEquals(2000.0, r.ridden[1].first, 60.0)
    }

    @Test fun noiseDoesNotJumpToALaterPassInTheSameDirection() {
        // East 100 m, a small loop, and east again 10 m to the north.
        val r = RouteProgress(path(390.0, 0.0 to 0.0, 100.0 to 0.0, 100.0 to 30.0, 0.0 to 30.0, 0.0 to 10.0, 140.0 to 10.0))
        for (x in 0..90 step 5) r.at(x.toDouble(), if (x == 50) 9.0 else 0.0, 90.0, x.toDouble())
        assertEquals(90.0, r.posM!!, 2.0)
    }

    @Test fun whereTheRoutePassesTwiceOnlyTheKarooCanDecide() {
        // The same lap twice.
        val lap = path(8000.0, 0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 1000.0, 0.0 to 1000.0, 0.0 to 0.0,
            1000.0 to 0.0, 1000.0 to 1000.0, 0.0 to 1000.0, 0.0 to 0.0)
        assertNull(pt(500.0, 0.0).let { lap.nearUnambiguous(it[0], it[1], 90.0) })
        val r = RouteProgress(lap)
        r.at(500.0, 0.0, 90.0, 5000.0)
        assertNull(r.posM)
        for (d in 0..200 step 10) r.at(510.0 + d, 0.0, 90.0, 5010.0 + d, 4520.0 + d)
        assertEquals(4710.0, r.posM!!, 1.0)
    }

    @Test fun routeLoadedMidRideStartsFromItsLoading() {
        val r = RouteProgress(uShape, baseOdoM = 13000.0)
        for (d in 0..210 step 10) r.at(5000.0 + d, 0.0, 90.0, 13010.0 + d)
        assertEquals(5210.0, r.posM!!, 1.0)
        assertTrue(r.ridden.single().first > 4900.0)
    }

    @Test fun aNewRideStartsClean() {
        val r = RouteProgress(uShape)
        for (d in 0..2000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        r.at(0.0, 0.0, null, 0.0)
        assertEquals(0.0, r.posM!!, 1.0)
        assertEquals(0.0, r.ridden.single().second, 1.0)
    }

    @Test fun aRestartKeepsWhatWasSkipped() {
        val a = RouteProgress(uShape)
        for (d in 0..1000 step 10) a.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        for (i in 1..20) a.at(1000.0, i * 10.0, 0.0, 1000.0 + i * 10)
        for (i in 1..30) a.at(1000.0 - i * 10, 200.0, 270.0, 1200.0 + i * 10)
        val b = RouteProgress(uShape, 0.0, a.save())
        b.at(600.0, 200.0, 270.0, 1600.0) // 100 m further on
        assertEquals(19600.0, b.posM!!, 2.0)
        assertEquals(2, b.ridden.size)
        // 1.4 km done of the 2 km this ride does of the route, not 97 %.
        assertEquals(0.7f, routeFraction(RouteLength(20200.0, false, b.ridden, b.posM), 600.0)!!, 0.03f)
    }

    @Test fun aRoadThatOnlyCrossesTheRouteIsNotAPlaceOnIt() {
        val r = RouteProgress(uShape)
        for (d in 0..3000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        // North-west across the way back (heading 315, the route's is 270).
        for (i in 1..60) r.at(3000.0 - i * 7.07, i * 7.07, 315.0, 3000.0 + i * 10)
        assertEquals(3000.0, r.posM!!, 60.0)
        assertTrue(r.lost)
    }

    @Test fun joiningFurtherOnDoesNotCountTheStart() {
        val r = RouteProgress(uShape)
        for (d in 0..10000 step 10) r.at(8000.0, -10000.0 + d, 0.0, d.toDouble()) // from home to km 8
        for (d in 10..500 step 10) r.at(8000.0 + d, 0.0, 90.0, 10000.0 + d)
        assertEquals(8500.0, r.posM!!, 1.0)
        assertTrue(r.ridden.single().first > 7900.0)
    }

    @Test fun startedLateOnTheRouteCountsItAll() {
        val r = RouteProgress(uShape)
        for (d in 0..300 step 10) r.at(8000.0 + d, 0.0, 90.0, 8000.0 + d)
        assertEquals(0.0 to 8300.0, r.ridden.single().let { it.first to Math.round(it.second).toDouble() })
    }

    @Test fun reachingTheStartAlongTheLastKilometresStartsClean() {
        // 40 km square loop; the rider joins at km 37.
        val r = RouteProgress(path(40000.0, 0.0 to 0.0, 10000.0 to 0.0, 10000.0 to 10000.0, 0.0 to 10000.0, 0.0 to 0.0))
        for (d in 0..5000 step 10) r.at(-5000.0 + d, 3000.0, 90.0, d.toDouble())
        for (d in 10..3000 step 10) {
            r.at(0.0, 3000.0 - d, 180.0, 5000.0 + d)
            assertTrue(r.ridden.isEmpty()) // on the way to the start: 0 %, not almost 100
        }
        assertEquals(40000.0, r.posM!!, 1.0)
        for (d in 10..1000 step 10) r.at(d.toDouble(), 0.0, 90.0, 8000.0 + d)
        assertEquals(1000.0, r.posM!!, 1.0)
        assertEquals(0.0, r.ridden.single().first, 0.0)
        assertEquals(1000.0, r.ridden.single().second, 1.0)
    }

    @Test fun finishingALoopAfterAShortcutStillCounts() {
        val r = RouteProgress(path(40000.0, 0.0 to 0.0, 10000.0 to 0.0, 10000.0 to 10000.0, 0.0 to 10000.0, 0.0 to 0.0))
        for (d in 0..3000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        for (d in 10..3000 step 10) r.at(3000.0, d.toDouble(), 0.0, 3000.0 + d)
        for (d in 10..2990 step 10) r.at(3000.0 - d, 3000.0, 270.0, 6000.0 + d)
        for (d in 10..3000 step 10) r.at(0.0, 3000.0 - d, 180.0, 9000.0 + d)
        assertEquals(40000.0, r.posM!!, 1.0)
        assertEquals(2, r.ridden.size)
        assertEquals(6000.0, r.ridden.sumOf { it.second - it.first }, 150.0)
    }

    @Test fun theKaroosDistanceTellsWhichPassTheWayBackJoins() {
        // Out and back over 5 km; the way back, 1 km long, meets it 2 km from the start: at km 2 or at km 8.
        val route = path(10000.0, 0.0 to 0.0, 5000.0 to 0.0, 0.0 to 0.0)
        val way = WayBack(listOf(pt(2000.0, 1000.0), pt(2000.0, 0.0)), route)
        fun join(y: Double, left: Double?) = pt(2000.0, y).let { way.joinM(it[0], it[1], left) }
        assertEquals(2000.0, join(1000.0, 9000.0)!!, 1.0)
        assertEquals(8000.0, join(1000.0, 3000.0)!!, 1.0)
        assertEquals(8000.0, join(400.0, 2400.0)!!, 1.0) // further along it
        assertNull(join(1000.0, null))
        assertNull(join(1000.0, 6000.0)) // in between: unknown
        // A single pass needs no distance.
        val once = WayBack(listOf(pt(5000.0, 1000.0), pt(5000.0, 0.0)), path(20000.0, 0.0 to 0.0, 20000.0 to 0.0))
        assertEquals(5000.0, pt(5000.0, 1000.0).let { once.joinM(it[0], it[1], null) }!!, 1.0)
    }

    @Test fun aGapWithoutFixesIsRiddenIfTheMetresMatch() {
        val a = RouteProgress(uShape)
        for (d in 0..2000 step 10) a.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        val b = RouteProgress(uShape, 0.0, a.save()) // restart, and nobody looks for 6 km
        b.at(8000.0, 0.0, 90.0, 8050.0)
        b.at(8010.0, 0.0, 90.0, 8060.0)
        assertEquals(8010.0, b.posM!!, 1.0)
        assertEquals(1, b.ridden.size)
    }

    @Test fun aDetourWithoutGpsIsNotRidden() {
        val r = RouteProgress(uShape)
        for (d in 0..2000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        for (d in 0..100 step 10) r.at(3000.0 + d, 0.0, 90.0, 8000.0 + d) // 6 km for 1 km of route
        assertEquals(3100.0, r.posM!!, 1.0)
        assertEquals(2100.0, r.ridden.sumOf { it.second - it.first }, 20.0)
    }

    @Test fun aBadFixJustBeforeAGapDoesNotLoseIt() {
        val r = RouteProgress(uShape)
        for (d in 0..2000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        r.at(2010.0, 70.0, 90.0, 2010.0)
        for (d in 0..100 step 10) r.at(4010.0 + d, 0.0, 90.0, 4010.0 + d)
        assertEquals(4110.0, r.posM!!, 1.0)
        assertEquals(4110.0, r.ridden.single().second, 1.0)
    }

    @Test fun oneUnmatchedFixDoesNotRestartTheSearch() {
        val r = RouteProgress(uShape)
        for (d in 0..5000 step 10) r.at(8000.0, -5000.0 + d, 0.0, d.toDouble())
        for (d in 10..250 step 10) r.at(8000.0 + d, 0.0, if (d == 150) 0.0 else 90.0, 5000.0 + d)
        assertEquals(8250.0, r.posM!!, 1.0)
    }

    @Test fun aBadFixJustAfterAGapDoesNotLoseIt() {
        val r = RouteProgress(uShape)
        for (d in 0..2000 step 10) r.at(d.toDouble(), 0.0, 90.0, d.toDouble())
        r.at(4000.0, 70.0, 90.0, 4000.0)
        for (d in 10..100 step 10) r.at(4000.0 + d, 0.0, 90.0, 4000.0 + d)
        assertEquals(4100.0, r.posM!!, 1.0)
        assertEquals(4100.0, r.ridden.single().second, 1.0)
    }

    @Test fun touchingTheRouteAgainAfterOtherStreetsIsNotHavingRiddenIt() {
        val r = RouteProgress(uShape)
        for (d in 0..5000 step 10) r.at(8000.0, -5000.0 + d, 0.0, d.toDouble())
        for (d in 10..100 step 10) r.at(8000.0 + d, 0.0, 90.0, 5000.0 + d)
        for (d in 110..1100 step 10) r.at(8000.0 + d, 1000.0, 90.0, 5000.0 + d)
        for (d in 1110..1170 step 10) r.at(8000.0 + d, 0.0, 90.0, 5000.0 + d)
        assertTrue(r.ridden.isEmpty())
    }

    @Test fun reachingTheStartOfALoopLoadedMidRideStartsClean() {
        val r = RouteProgress(path(40000.0, 0.0 to 0.0, 10000.0 to 0.0, 10000.0 to 10000.0, 0.0 to 10000.0, 0.0 to 0.0), 30000.0)
        for (d in 0..5000 step 10) r.at(-5000.0 + d, 3000.0, 90.0, 30000.0 + d)
        for (d in 10..2900 step 10) r.at(0.0, 3000.0 - d, 180.0, 35000.0 + d)
        assertTrue(r.ridden.isEmpty())
    }

    @Test fun aSkippedPartCountsAsDoneOnceLeftOneKilometreBehind() {
        val ridden = listOf(0.0 to 11254.0, 13458.0 to 18640.0, 20412.0 to 20677.0, 21335.0 to 21884.0)
        val justSkipped = listOf(0.0 to 11254.0, 13458.0 to 14400.0)
        assertEquals(justSkipped, leftBehind(justSkipped, 14400.0))
        assertEquals(listOf(0.0 to 14458.0), leftBehind(listOf(0.0 to 11254.0, 13458.0 to 14458.0), 14458.0))
        assertEquals(listOf(0.0 to 20677.0, 21335.0 to 21884.0), leftBehind(ridden, 21884.0))
        assertEquals(ridden, leftBehind(ridden, 11300.0)) // turned back to ride it
        assertEquals(listOf(0.0 to 9500.0), leftBehind(listOf(8000.0 to 9500.0), 9500.0)) // joined further on
        assertEquals(emptyList<Pair<Double, Double>>(), leftBehind(emptyList(), 39000.0)) // on the way to the start of a loop
    }

    @Test fun ledBackToASkippedPartItsColoursReturn() {
        val ridden = listOf(0.0 to 11254.0, 13458.0 to 14500.0)
        val at = RoutePosition(RouteId("", false, 22700.0), 14500.0, false, true, ridden, 0L)
        assertEquals(listOf(0.0 to 14500.0), at.drawnRidden())
        assertEquals(ridden, at.copy(joinM = 11254.0).drawnRidden())
        assertEquals(listOf(0.0 to 14500.0), at.copy(joinM = 15000.0).drawnRidden())
        assertNull(at.copy(posM = null).drawnRidden())
    }

    @Test fun splitsAtTheEdgesOfWhatWasRidden() {
        assertEquals(
            listOf(Triple(0.0, 10.0, true), Triple(10.0, 80.0, false), Triple(80.0, 90.0, true), Triple(90.0, 100.0, false)),
            splitRidden(0.0, 100.0, listOf(-5.0 to 10.0, 80.0 to 90.0, 95.0 to 95.0)),
        )
        assertEquals(listOf(Triple(0.0, 5.0, false)), splitRidden(0.0, 5.0, emptyList()))
    }
}
