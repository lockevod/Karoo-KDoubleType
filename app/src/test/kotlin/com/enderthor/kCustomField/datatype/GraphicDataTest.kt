package com.enderthor.kCustomField.datatype

import io.hammerhead.karooext.models.BatteryStatus
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType.Field
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile.PreferredUnit.UnitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GraphicDataTest {
    private fun state(vararg v: Pair<String, Double>) = StreamState.Streaming(DataPoint("t", mapOf(*v)))
    private fun text(s: Any?) = gearsOf(s).let { (f, r) -> gearText(f, r) }
    private fun ratio(s: Any?) = gearsOf(s).let { (f, r) -> gearRatio(f, r) }

    private val full = state(
        Field.SHIFTING_FRONT_GEAR to 2.0, Field.SHIFTING_FRONT_GEAR_MAX to 2.0, Field.SHIFTING_FRONT_GEAR_TEETH to 50.0,
        Field.SHIFTING_REAR_GEAR to 7.0, Field.SHIFTING_REAR_GEAR_MAX to 12.0, Field.SHIFTING_REAR_GEAR_TEETH to 17.0,
    )

    @Test fun `teeth when both sides have them`() {
        assertEquals("50×17", text(full))
        assertEquals(50 / 17.0, ratio(full)!!, 1e-9)
        assertEquals(Gear(7, 12, 17), gearsOf(full).second)
    }

    @Test fun `positions and no ratio when any teeth are missing or 0`() {
        val s = state(Field.SHIFTING_FRONT_GEAR to 2.0, Field.SHIFTING_FRONT_GEAR_TEETH to 50.0,
            Field.SHIFTING_REAR_GEAR to 7.0, Field.SHIFTING_REAR_GEAR_TEETH to 0.0)
        assertEquals("F2\u00A0R7", text(s))
        assertNull(ratio(s))
    }

    @Test fun `single ring without front data`() {
        assertEquals("28", text(state(Field.SHIFTING_REAR_GEAR to 4.0, Field.SHIFTING_REAR_GEAR_TEETH to 28.0)))
        assertEquals("R4", text(state(Field.SHIFTING_REAR_GEAR to 4.0)))
    }

    @Test fun `no gears`() {
        for (s in listOf(null, StreamState.Searching, StreamState.NotAvailable, state(), state(Field.SHIFTING_FRONT_GEAR to 1.0)))
            assertEquals("--", text(s))
    }

    @Test fun `count smaller than the position or absurd is ignored`() {
        assertNull(gearsOf(state(Field.SHIFTING_REAR_GEAR to 12.0, Field.SHIFTING_REAR_GEAR_MAX to 11.0)).second!!.count)
        assertNull(gearsOf(state(Field.SHIFTING_REAR_GEAR to 1.0, Field.SHIFTING_REAR_GEAR_MAX to 255.0)).second!!.count)
    }

    @Test fun `battery is a level and the weakest derailleur wins`() {
        assertEquals("FULL", batteryText(shiftingBattery(state(Field.SHIFTING_BATTERY_STATUS to 0.0))))
        val s = state(Field.SHIFTING_BATTERY_STATUS_FRONT_DERAILLEUR to 1.0, Field.SHIFTING_BATTERY_STATUS_REAR_DERAILLEUR to 3.0)
        assertEquals(BatteryStatus.LOW, shiftingBattery(s))
        assertNull(shiftingBattery(state(Field.SHIFTING_BATTERY_STATUS to 5.0)))
        assertEquals("--", batteryText(shiftingBattery(StreamState.Searching)))
    }

    @Test fun `route fraction only with a route`() {
        val r = RouteLength(100_000.0, false)
        assertEquals(0.62f, routeFraction(r, 38_000.0)!!, 1e-6f)
        assertEquals(0f, routeFraction(r, 100_500.0)!!, 0f)
        assertNull(routeFraction(r, 0.0))
        assertNull(routeFraction(r, null))
        assertNull(routeFraction(null, 38_000.0))
        assertNull(routeFraction(r.copy(rejoining = true), 38_000.0))
    }

    @Test fun `route fraction from GPS does not count what was skipped nor jump without GPS`() {
        val r = RouteLength(20_000.0, false, ridden = listOf(0.0 to 2_000.0), posM = 18_000.0, atMs = 1_000)
        assertEquals(0.5f, routeFraction(r, 2_000.0, 2_000)!!, 1e-6f)
        assertEquals(0.5f, routeFraction(r, 2_000.0, 60_000)!!, 1e-6f) // stale: what the Karoo says is left
        assertEquals(0.8f, routeFraction(r, 500.0, 60_000)!!, 1e-6f)
        assertEquals(0.5f, routeFraction(r.copy(rejoining = true), 500.0, 60_000)!!, 1e-6f) // held
        assertEquals(0f, routeFraction(RouteLength(20_000.0, false, emptyList(), null), 10_000.0)!!, 0f) // loaded at km 10
        assertNull(routeFraction(r, 0.0, 2_000))
    }

    @Test fun `road already ridden is not left`() {
        // A 40 km loop joined at km 12, back at its start and then home.
        fun at(pos: Double, ridden: List<Pair<Double, Double>>) = routeFraction(RouteLength(40_000.0, false, ridden, pos), 1.0)!!
        assertEquals(1f, at(40_000.0, listOf(12_000.0 to 40_000.0)), 1e-6f)
        assertEquals(0.7f, at(0.0, listOf(12_000.0 to 40_000.0)), 1e-6f)
        assertEquals(1f, at(12_000.0, listOf(0.0 to 40_000.0)), 1e-6f)
        // Another lap of a loop already ridden.
        assertEquals(1f, at(500.0, listOf(0.0 to 40_000.0)), 1e-6f)
    }

    @Test fun `route cells are replaced without a route, never duplicated`() {
        val avg = KarooAction.AVERAGE_SPEED
        assertEquals(listOf(avg, KarooAction.MAX_SPEED, KarooAction.SPEED_LAP),
            withoutRoute(listOf(avg, KarooAction.DISTANCE_REMAIN, KarooAction.TIMETODEST)))
        assertEquals(listOf(KarooAction.MAX_SPEED, KarooAction.DISTANCE_REMAIN, avg),
            withoutRoute(listOf(KarooAction.MAX_SPEED, KarooAction.DISTANCE_REMAIN, avg)))
    }

    @Test fun `units, truncated distance and missing data`() {
        assertEquals(36.0, shownValue(state(Field.SPEED to 10.0), KarooAction.SPEED, UnitType.METRIC)!!, 1e-9)
        assertEquals(22.37, shownValue(state(Field.SPEED to 10.0), KarooAction.SPEED, UnitType.IMPERIAL)!!, 1e-9)
        assertNull(shownValue(StreamState.Searching, KarooAction.SPEED, UnitType.METRIC))
        assertEquals("48.6", oneDecimal(KarooAction.DISTANCE, 48.69))
        assertEquals("32.5", oneDecimal(KarooAction.SPEED, 32.46))
    }

    @Test fun `delta against the average`() {
        assertEquals("+2.1", speedDelta(32.4, 30.3))
        assertEquals("-12", speedDelta(18.6, 30.3))
        assertEquals("+0.0", speedDelta(30.26, 30.3))
        assertEquals(null, speedDelta(null, 30.3))
        assertEquals(null, speedDelta(28.8, 0.0))
        // same tenths on screen = same marker, so the frame is not sent again
        assertEquals(speedBandMarker(30.0, 30.31), speedBandMarker(30.04, 30.34))
        // a tenth more of average does not move the marker (Codex: 30.0 against 42.0 and 42.1, bar without notch)
        assertEquals(speedBandMarker(30.0, 42.0), speedBandMarker(30.0, 42.1))
        assertEquals(speedBandMarker(30.0, 30.3), speedBandMarker(30.0, 30.4))
        // the text and the bar never disagree at the start of a ride
        assertEquals(null, speedDelta(0.02, 0.01))
        assertEquals("-0.1", speedDelta(0.14, 0.16))
        // band bar: the average is the middle of the middle band, 10 % of it per band, clamped at the ends
        assertEquals(0.5f, speedBandMarker(30.0, 30.0)!!, 0.001f)
        assertEquals(3, currentSegment(speedBandMarker(31.4, 30.0), SPEED_BANDS.size))
        assertEquals(4, currentSegment(speedBandMarker(32.4, 30.3), SPEED_BANDS.size))
        assertEquals(0, currentSegment(speedBandMarker(5.0, 30.0), SPEED_BANDS.size))
        assertEquals(6, currentSegment(speedBandMarker(70.0, 30.0), SPEED_BANDS.size))
        assertEquals(null, speedBandMarker(28.8, 0.0))
    }

    @Test fun `missing distance to destination is not read from the fields next to it`() {
        assertNull(climbRawValue(state(Field.NAVIGATION_STATE to 1.0, Field.ON_ROUTE to 1.0), KarooAction.DISTANCE_REMAIN))
        assertEquals(900.0, climbRawValue(state(Field.NAVIGATION_STATE to 1.0, Field.DISTANCE_TO_DESTINATION to 900.0), KarooAction.DISTANCE_REMAIN)!!, 0.0)
    }
}
