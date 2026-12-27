package com.enderthor.kCustomField.datatype

import org.junit.Assert.*
import org.junit.Test

class ClimbProfileMathTest {
    private fun enc(v: Long): String {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        val sb = StringBuilder()
        while (x >= 0x20) { sb.append((((x and 0x1f) or 0x20) + 63).toInt().toChar()); x = x shr 5 }
        sb.append((x + 63).toInt().toChar())
        return sb.toString()
    }
    private fun encode(pts: List<ProfilePoint>): String {
        var a = 0L; var b = 0L
        return pts.joinToString("") { p ->
            val na = (p.distM * 10).toLong(); val nb = (p.elevM * 10).toLong()
            enc(na - a) + enc(nb - b).also { a = na; b = nb }
        }
    }
    private val line = listOf(ProfilePoint(0.0, 100.0), ProfilePoint(250.0, 112.5), ProfilePoint(400.0, 100.0))

    @Test fun decodeRoundTrip() = assertEquals(line, decodeElevationPolyline(encode(line)))
    @Test fun decodeEmptyAndMalformed() {
        assertTrue(decodeElevationPolyline("").isEmpty())
        assertTrue(decodeElevationPolyline("~").isEmpty())      // truncated continuation
        assertTrue(decodeElevationPolyline("_p~").isEmpty())    // odd value count
        assertTrue(decodeElevationPolyline("\u0001 !").isEmpty())
    }

    @Test fun blocks100() {
        val b = toBlocks(line, 100)
        assertEquals(4, b.size)
        assertEquals(100.0, b[0].lengthM, 1e-9)
        assertEquals(5.0, b[0].grade, 1e-9)           // 250 m at 5%
        assertEquals(105.0, b[1].elevStartM, 1e-9)
        assertEquals(300.0, b[3].startM, 1e-9)
    }
    @Test fun blocks200ShortLast() {
        val b = toBlocks(line, 200)
        assertEquals(2, b.size)
        assertEquals(200.0, b[1].lengthM, 1e-9)
        assertEquals(400.0, b.last().startM + b.last().lengthM, 1e-9)
        val c = toBlocks(line, 300)
        assertEquals(100.0, c[1].lengthM, 1e-9)
        assertTrue(toBlocks(emptyList(), 100).isEmpty())
    }
    @Test fun blockBoundaryInterpolates() {
        val b = toBlocks(line, 200)
        // elev at 200 = 100 + 12.5*0.8 = 110; at 400 = 100 -> grade -5%
        assertEquals(110.0, b[1].elevStartM, 1e-9)
        assertEquals(-5.0, b[1].grade, 1e-9)
    }

    /** Dense, sparse and repeated points: every block edge must match a plain search of the whole profile. */
    @Test fun blocksMatchPlainInterpolation() {
        val r = java.util.Random(7)
        var d = 0.0
        val pts = List(3_000) { i -> ProfilePoint(d, r.nextInt(900).toDouble()).also { d += if (i % 5 == 0) 0.0 else r.nextInt(300) / 2.0 } }
        fun elev(x: Double): Double {
            if (x <= pts.first().distM) return pts.first().elevM
            val k = (1 until pts.size).firstOrNull { x <= pts[it].distM } ?: return pts.last().elevM
            val (q, p) = pts[k - 1] to pts[k]
            return if (p.distM <= q.distM) p.elevM else q.elevM + (p.elevM - q.elevM) * (x - q.distM) / (p.distM - q.distM)
        }
        val b = toBlocks(pts, 100)
        assertEquals(pts.last().distM, b.last().startM + b.last().lengthM, 1e-6)
        b.forEach {
            assertEquals(elev(it.startM), it.elevStartM, 1e-9)
            assertEquals((elev(it.startM + it.lengthM) - elev(it.startM)) / it.lengthM * 100, it.grade, 1e-6)
        }
    }

    @Test fun reverse() {
        val r = reverseProfile(line, 400.0)
        assertEquals(listOf(0.0, 150.0, 400.0), r.map { it.distM })
        assertEquals(listOf(100.0, 112.5, 100.0), r.map { it.elevM })
    }

    private val blocks = toBlocks(line, 100)
    private val climbs = listOf(ClimbSpan(100.0, 150.0))
    @Test fun windowInClimbAndEdges() {
        val w = profileWindow(blocks, climbs, 150.0, 400.0, false)!!
        assertTrue(w.inClimb); assertEquals(100.0, w.fromM, 0.0); assertEquals(250.0, w.toM, 0.0)
        assertEquals(100.0, w.blocks.first().startM, 0.0)
        assertEquals(250.0, w.blocks.last().let { it.startM + it.lengthM }, 1e-9)
        assertTrue(profileWindow(blocks, climbs, 100.0, 400.0, false)!!.inClimb)
        assertTrue(profileWindow(blocks, climbs, 250.0, 400.0, false)!!.inClimb)
    }
    @Test fun windowOffClimb() {
        assertNull(profileWindow(blocks, climbs, 300.0, 400.0, false))
        val w = profileWindow(blocks, climbs, 300.0, 400.0, true)!!
        assertFalse(w.inClimb); assertEquals(0.0, w.fromM, 0.0); assertEquals(400.0, w.toM, 0.0) // whole route
        assertEquals(300.0, w.posM, 0.0)
        assertNull(profileWindow(blocks, climbs, 400.0, 400.0, true))
        assertNull(profileWindow(blocks, climbs, 500.0, 400.0, true))
    }

    @Test fun next() {
        val n = nextBlock(blocks, 150.0)!!
        assertEquals(50.0, n.metresUntil, 1e-9); assertEquals(-5.0 / 3, n.grade, 1e-9) // 200..300: 110 -> 108.33
        assertNull(nextBlock(blocks, 300.0))
        assertNull(nextBlock(emptyList(), 0.0))
    }

    @Test fun averageAndTime() {
        assertEquals(8.0, averageGradeRemaining(40.0, 500.0)!!, 1e-9)
        assertNull(averageGradeRemaining(null, 500.0)); assertNull(averageGradeRemaining(40.0, null))
        assertNull(averageGradeRemaining(40.0, 0.0))
        assertEquals(1800L, timeToTopSeconds(300.0, 600.0))
        assertNull(timeToTopSeconds(null, 600.0)); assertNull(timeToTopSeconds(300.0, null))
        assertNull(timeToTopSeconds(300.0, 50.0)); assertNull(timeToTopSeconds(0.0, 600.0))
    }
}

class ProfileFrameKeyTest {
    private fun win(pos: Double) = ProfileWindow(emptyList(), 1000.0, 3000.0, pos, true)
    private fun key(w: ProfileWindow, wpx: Int = 400, hpx: Int = 200) =
        ProfileFrameKey(w.fromM, w.toM, markerPx(w, wpx), wpx, hpx, 100, 7, false)

    @Test fun markerPxStartMiddleEnd() {
        assertEquals(0, markerPx(win(1000.0), 400))
        assertEquals(200, markerPx(win(2000.0), 400))
        assertEquals(400, markerPx(win(3000.0), 400))
    }
    @Test fun markerPxClampedOutside() {
        assertEquals(0, markerPx(win(500.0), 400))
        assertEquals(400, markerPx(win(9000.0), 400))
    }
    @Test fun samePixelSameKey() {
        // 2000 m window over 400 px = 5 m/px
        assertEquals(key(win(2000.0)), key(win(2001.0)))
    }
    @Test fun nextPixelDifferentKey() = assertNotEquals(key(win(2000.0)), key(win(2006.0)))
    @Test fun sizeChangeDifferentKey() {
        assertNotEquals(key(win(2000.0)), key(win(2000.0), wpx = 480))
        assertNotEquals(key(win(2000.0)), key(win(2000.0), hpx = 170))
    }
    @Test fun nothingRiddenIsNotRiddenUnknown() =
        assertNotEquals(riddenPx(win(2000.0).copy(ridden = null), 400), riddenPx(win(2000.0).copy(ridden = emptyList()), 400))
    @Test fun degenerateWindowIsZero() =
        assertEquals(0, markerPx(ProfileWindow(emptyList(), 5.0, 5.0, 5.0, true), 400))

    @Test fun mergeBlocksKeepsElevationAndLength() {
        // 4 x 100 m: +5 %, +5 %, -5 %, +15 % -> two 200 m blocks of +5 % and +5 %
        val b = listOf(
            ProfileBlock(0.0, 100.0, 5.0, 100.0), ProfileBlock(100.0, 100.0, 5.0, 105.0),
            ProfileBlock(200.0, 100.0, -5.0, 110.0), ProfileBlock(300.0, 100.0, 15.0, 105.0),
        )
        val m = mergeBlocks(b, 200.0)
        assertEquals(2, m.size)
        assertEquals(200.0, m[0].lengthM, 1e-9); assertEquals(5.0, m[0].grade, 1e-9); assertEquals(100.0, m[0].elevStartM, 1e-9)
        assertEquals(200.0, m[1].startM, 1e-9); assertEquals(5.0, m[1].grade, 1e-9)
        assertEquals(b, mergeBlocks(b, 50.0)) // already long enough: untouched
    }

    @Test fun detectsClimbsTheKarooDoesNotFlag() {
        // flat 1 km, then 800 m at 6 % with a 100 m flat dip in the middle, then flat
        val b = ArrayList<ProfileBlock>()
        var e = 100.0
        fun add(start: Double, grade: Double) { b += ProfileBlock(start, 100.0, grade, e); e += grade }
        for (i in 0 until 10) add(i * 100.0, 0.0)
        for (i in 10 until 14) add(i * 100.0, 6.0)
        add(1400.0, 0.0)
        for (i in 15 until 19) add(i * 100.0, 6.0)
        for (i in 19 until 25) add(i * 100.0, 0.0)
        val c = detectClimbs(b)
        assertEquals(1, c.size)
        assertEquals(1000.0, c[0].startM, 1e-9); assertEquals(900.0, c[0].lengthM, 1e-9)
        assertEquals(48.0, gainBetween(b, 1000.0, 1900.0), 1e-9)
        // a Karoo climb wins over an overlapping detected one
        assertEquals(listOf(ClimbSpan(950.0, 1000.0)), withDetectedClimbs(listOf(ClimbSpan(950.0, 1000.0)), c))
        // too gentle: not a climb
        assertTrue(detectClimbs(b.map { it.copy(grade = if (it.grade > 0) 2.5 else 0.0) }).isEmpty())
    }

    @Test fun aFalseFlatIsNotAClimbNorPartOfTheNextOne() {
        val b = (0 until 40).map { i -> ProfileBlock(i * 100.0, 100.0, if (i < 30) 3.5 else 8.0, 0.0) }
        assertEquals(listOf(ClimbSpan(3000.0, 1000.0)), detectClimbs(b))
    }

    private fun road(vararg parts: Pair<Int, Double>, from: Double = 0.0): List<ProfileBlock> =
        parts.flatMap { (n, g) -> List(n) { g } }.mapIndexed { i, g -> ProfileBlock(from + i * 100.0, 100.0, g, 0.0) }

    @Test fun aSteppedClimbIsOneClimb() {
        assertEquals(listOf(ClimbSpan(0.0, 3200.0)), detectClimbs(road(4 to 8.0, 3 to 3.0, 4 to 8.0, 3 to 3.0, 4 to 8.0, 3 to 3.0, 4 to 8.0, 3 to 3.0, 4 to 8.0)))
        // a flat of 300 m does separate them
        assertEquals(2, detectClimbs(road(8 to 7.0, 3 to 0.0, 8 to 7.0)).size)
    }

    @Test fun aSteadyFivePercentWithNoiseIsStillAClimb() {
        assertEquals(1, detectClimbs(road(5 to 5.4, 5 to 4.2, 5 to 5.1, 5 to 4.3)).size) // averages 4.75
        assertTrue(detectClimbs(road(60 to 3.0)).isEmpty())
    }

    @Test fun anEasingOfExactlyTheMaximumJoinsAtFractionalDistances() {
        for (k in 0..99) assertEquals(1, detectClimbs(road(6 to 7.0, 2 to 0.0, 6 to 7.0, from = k * 0.37)).size)
    }

    @Test fun aListedClimbKeepsItsEndWhenTheStreamsAreOutOfStep() {
        val b = road(40 to 6.0)
        val c = listOf(ClimbSpan(0.0, 3024.0))
        for (d in listOf(520.0, 524.0, 528.0)) assertEquals(c[0], currentClimb(c, b, 2500.0, d))
    }

    @Test fun oneEasyBlockNearTheTopDoesNotRestartTheClimb() {
        val b = road(10 to 0.0, 4 to 6.0, 1 to 0.6, 1 to 3.0)
        assertEquals(1000.0, currentClimb(emptyList(), b, 1510.0, 22.0)!!.startM, 0.0)
        assertTrue(currentClimb(emptyList(), road(20 to 0.0), 1500.0, 5.0)!!.lengthM >= 50.0)
    }

    @Test fun climbIsFoundWhileTheKarooLeadsBackToTheRoute() {
        // 5 km route, climb 1000-3000; both Karoo distances include a 600 m way back to the start.
        val climbs = listOf(ClimbSpan(1000.0, 2000.0))
        assertEquals(climbs[0], rejoinClimb(climbs, 5000.0, 5600.0, 3600.0))
        // A long detour that joins just under the top: still that climb, whatever the distances.
        assertEquals(climbs[0], rejoinClimb(climbs, 5000.0, 4500.0, 2500.0))
        // The top is the finish and the remaining distance ticked first.
        assertEquals(ClimbSpan(4000.0, 1000.0), rejoinClimb(listOf(ClimbSpan(4000.0, 1000.0)), 5000.0, 990.0, 1000.0))
        assertNull(rejoinClimb(climbs, 5000.0, 5600.0, null))
        assertNull(rejoinClimb(climbs, 5000.0, 0.0, 300.0))
        assertNull(rejoinClimb(climbs, 5000.0, 5600.0, 300.0)) // the climb is on the way back
        // Where the way back meets the route: a top before it is not on the route's part to ride.
        assertNull(rejoinClimb(climbs, 5000.0, 4500.0, 2500.0, joinM = 3500.0))
        assertEquals(ClimbSpan(2500.0, 500.0), rejoinClimb(climbs, 5000.0, 4500.0, 2500.0, joinM = 2500.0))
        val w = wholeClimbWindow(road(10 to 0.0, 20 to 7.0, 20 to 0.0), climbs[0])
        assertEquals(listOf(1000.0, 3000.0), listOf(w.fromM, w.toM))
        assertEquals(false, w.marker)
    }

    @Test fun currentClimbFollowsTheKaroosDistanceToTop() {
        val b = (0 until 30).map { i -> ProfileBlock(i * 100.0, 100.0, if (i in 10..19) 6.0 else 0.0, 100.0) }
        // listed climb holding the top
        assertEquals(ClimbSpan(1000.0, 1000.0), currentClimb(listOf(ClimbSpan(1000.0, 1000.0)), b, 1500.0, 500.0))
        // no list: start walked back over the uphill blocks
        assertEquals(ClimbSpan(1000.0, 1000.0), currentClimb(emptyList(), b, 1500.0, 500.0))
        // no distance to top: falls back to the list
        assertEquals(ClimbSpan(1000.0, 1000.0), currentClimb(listOf(ClimbSpan(1000.0, 1000.0)), b, 1500.0, null))
        assertNull(currentClimb(emptyList(), b, 2500.0, 0.0))
        // position unknown: a climb at the start of the route is not the current one
        assertNull(currentClimb(listOf(ClimbSpan(0.0, 4000.0)), b, null, null))
    }

    @Test fun climbSectionsAndGradeAt() {
        // A moving window is always cut into the configured length, whatever the climb and the slot.
        for (w in listOf(237, 435, 474)) for (block in listOf(100.0, 200.0)) for (climb in listOf(500.0, 950.0, 3040.0)) {
            val n = climbSectionCount(w)
            assertEquals(block, climbSectionM(minOf(climb, n * block), block, n), 0.0)
        }
        assertEquals(400.0, climbSectionM(3000.0, 100.0, 8), 0.0) // a long climb drawn whole
        val b = listOf(ProfileBlock(0.0, 100.0, 2.0, 0.0), ProfileBlock(100.0, 100.0, 7.0, 2.0))
        assertEquals(7.0, gradeAt(b, 150.0)!!, 0.0)
        assertNull(gradeAt(b, 250.0))
    }

    @Test fun climbWindowMovesWithTheRiderAndSectionsStayOnTheRoad() {
        val b = (0 until 60).map { i -> ProfileBlock(i * 100.0, 100.0, 5.0 + (i % 3), 0.0) }
        val climb = ClimbSpan(0.0, 5000.0)
        fun window(pos: Double, c: ClimbSpan = climb) = climbWindow(b, c, pos, 100.0, 8)
        val w = window(2050.0)
        assertTrue(w.inClimb); assertEquals(2000.0, w.fromM, 0.0); assertEquals(2800.0, w.toM, 0.0)
        assertEquals(w.fromM, window(2120.0).fromM, 0.0)     // moves by whole sections, once the marker fits
        assertEquals(2100.0, window(2130.0).fromM, 0.0)
        assertEquals(4200.0, window(4900.0).fromM, 0.0)      // never past the top
        assertEquals(0.0, window(10.0).fromM, 0.0)           // never before the start
        assertEquals(listOf(5.0, 6.0, 7.0), climbSections(window(30.0), 100.0).take(3).map { Math.round(it.grade * 10) / 10.0 })
        // Climbs that do not start or end on a section: every other section is whole, all along the climb.
        for (section in listOf(100.0, 200.0)) for (c in listOf(ClimbSpan(1234.0, 3333.0), ClimbSpan(970.0, 1650.0), ClimbSpan(1250.0, 780.0))) {
            val top = c.startM + c.lengthM
            var pos = c.startM - 20
            while (pos <= top) {
                val win = climbWindow(b, c, pos, section, 8)
                assertTrue("$pos in $win", maxOf(pos, c.startM) in win.fromM..win.toM)
                assertTrue(win.fromM >= c.startM && win.toM <= top && win.toM - win.fromM <= 8 * section + 1e-6)
                for (s in climbSections(win, section))
                    if (s.startM > c.startM + 1e-6 && s.startM + s.lengthM < top - 1e-6) assertEquals("$pos $c", section, s.lengthM, 1e-6)
                pos += 10
            }
            assertEquals(top, climbWindow(b, c, top, section, 8).toM, 0.0)
        }
    }

    @Test fun elevationAtClampsToTheEnds() {
        val b = listOf(ProfileBlock(100.0, 100.0, 5.0, 10.0), ProfileBlock(200.0, 100.0, 10.0, 15.0))
        assertEquals(10.0, elevationAt(b, 0.0), 1e-9)
        assertEquals(12.5, elevationAt(b, 150.0), 1e-9)
        assertEquals(20.0, elevationAt(b, 250.0), 1e-9)
        assertEquals(25.0, elevationAt(b, 900.0), 1e-9)
    }

    @Test fun layoutGivesTheGraphTheLargestRowAndCapsTheBitmap() {
        for (h in listOf(100, 191, 300, 700)) {
            val l = climbLayout(474, h)
            assertEquals("strip at $h", h >= 140, l.stripH > 0)
            assertTrue("graph at $h", l.height - l.headerH - l.stripH > maxOf(l.headerH, l.stripH))
            assertTrue("pixels at $h", l.width * l.height <= 120_000)
        }
        assertEquals(474, climbLayout(474, 191).width) // the common slot is not scaled
        assertEquals(0, climbLayout(0, 0).height)
        assertEquals(36, climbLayout(474, 191).radarW) // full width: clear of the radar lane
        assertEquals(0, climbLayout(236, 191).radarW)
        val tall = climbLayout(474, 700)
        assertEquals(36f / 474, tall.radarW.toFloat() / tall.width, 0.003f) // scaled with the bitmap
    }

    @Test fun offRouteTimeIsKeptWhileItLastsOnTheSameRoute() {
        val since = offRouteSince(null, "a", true, 1000L)
        assertEquals("a" to 1000L, since)
        assertEquals("a" to 1000L, offRouteSince(since, "a", true, 40_000L)) // a new view of a carousel goes on counting
        assertNull(offRouteSince(since, "a", false, 41_000L)) // back on the route
        assertEquals("b" to 50_000L, offRouteSince(since, "b", true, 50_000L)) // another route starts again
    }
}
