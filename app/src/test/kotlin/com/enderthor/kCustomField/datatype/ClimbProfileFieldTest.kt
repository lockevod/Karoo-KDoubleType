package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Test

class ClimbProfileFieldTest {
    // riding order: climbs 0..400 (100 -> 140 m), then descends to 1000
    private val ride = listOf(ProfilePoint(0.0, 100.0), ProfilePoint(400.0, 140.0), ProfilePoint(1000.0, 80.0))

    @Test fun climbThatGainsIsKept() =
        assertEquals(listOf(ClimbSpan(0.0, 400.0)), orientClimbs(listOf(ClimbSpan(0.0, 400.0)), ride, 1000.0))

    @Test fun climbGivenInRouteOrderIsMirrored() =
        // the same climb expressed from the other end (route order): 1000 - 600 - 400 = 0
        assertEquals(listOf(ClimbSpan(0.0, 400.0)), orientClimbs(listOf(ClimbSpan(600.0, 400.0)), ride, 1000.0))

    @Test fun noProfileLeavesClimbsAlone() =
        assertEquals(listOf(ClimbSpan(600.0, 400.0)), orientClimbs(listOf(ClimbSpan(600.0, 400.0)), emptyList(), 1000.0))

    private val blocks = listOf(
        ProfileBlock(0.0, 100.0, 10.0, 0.0),
        ProfileBlock(100.0, 100.0, -5.0, 10.0),
        ProfileBlock(200.0, 100.0, 4.0, 5.0),
    )

    @Test fun remainingGainCountsOnlyClimbingParts() {
        assertEquals(14.0, remainingGainM(blocks, 0.0), 1e-9)
        assertEquals(5.0 + 4.0, remainingGainM(blocks, 50.0), 1e-9)
        assertEquals(2.0, remainingGainM(blocks, 250.0), 1e-9)
        assertEquals(0.0, remainingGainM(blocks, 300.0), 1e-9)
    }

    @Test fun durationFormats() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("6:05", formatDuration(365))
        assertEquals("1:00:01", formatDuration(3601))
        assertEquals("0:00", formatDuration(-3))
    }

    @Test fun inClimbOverlay() {
        val o = climbOverlay(7.44, 1200.0, NextBlock(12.6, 80.0), true, 2000.0, 150.0, null, null, false)
        assertEquals(ClimbOverlay("7.4%", "1200 m/h", "13% · 80 m", "Ø 7.5%", "2.0 km · 150 m · 7:30", "2.0 km", "150 m", "7:30"), o)
    }

    @Test fun missingValuesAreDashesNeverZero() {
        val o = climbOverlay(null, null, null, true, null, null, null, null, false)
        assertEquals(ClimbOverlay("--", "--", "--", "Ø --", "-- · -- · --", "--", "--", "--"), o)
        // VAM too low and distance to top 0: no time, no average
        val p = climbOverlay(Double.NaN, 10.0, null, true, 0.0, 50.0, null, null, false)
        assertEquals("--", p.grade)
        assertEquals("Ø --", p.avg)
        assertEquals("0.0 km · 50 m · --", p.summary)
    }

    @Test fun offClimbShowsRemainingRoute() {
        val o = climbOverlay(1.0, 0.0, null, false, null, null, 12345.0, 456.4, false)
        assertEquals("", o.avg)
        assertEquals("12.3 km · 456 m", o.summary)
        assertEquals("--", climbOverlay(1.0, 0.0, null, false, null, null, null, null, false).summary.substringBefore(" "))
    }

    @Test fun imperialUnits() {
        val o = climbOverlay(5.0, 300.0, NextBlock(8.0, 100.0), false, null, null, 1609.345, 100.0, true)
        assertEquals("984 ft/h", o.vam)
        assertEquals("8% · 328 ft", o.next)
        assertEquals("1.0 mi · 328 ft", o.summary)
    }

    @Test fun remainingDistanceTrust() {
        assertEquals(true, isTrustedRemaining(false, 1200.0))
        assertEquals(false, isTrustedRemaining(false, 0.0))   // no route computed yet
        assertEquals(false, isTrustedRemaining(false, null))
        assertEquals(false, isTrustedRemaining(true, 1200.0)) // rejoining
    }

    @Test fun nextBlockStopsAtTheClimbTop() {
        assertEquals(NextBlock(-5.0, 50.0), nextBlock(blocks, 50.0, 200.0))
        assertEquals(null, nextBlock(blocks, 150.0, 200.0))   // next block starts at the top
        assertEquals(NextBlock(4.0, 50.0), nextBlock(blocks, 150.0))
    }
}
