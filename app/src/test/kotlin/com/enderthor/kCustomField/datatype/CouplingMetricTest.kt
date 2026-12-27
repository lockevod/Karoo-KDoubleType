package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.*
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingMetricTest {
    private fun snap(state: DisplayState, p: Int?, band: Band?) =
        CouplingSnapshot.EMPTY.copy(state = state, percent = p, band = band)

    /** What a generic KDouble cell prints for [s], through the real value and format helpers. */
    private fun generic(s: CouplingSnapshot): String {
        val v = convertValue(StreamState.Streaming(couplingDataPoint(s)), KarooAction.COUPLING.convert,
            UserProfile.PreferredUnit.UnitType.METRIC, KarooAction.COUPLING.action)
        return ghostOrNumber(KarooAction.COUPLING, v, true)
    }

    @Test fun `no value shows dashes, never zero`() {
        assertTrue(couplingStreamValue(CouplingSnapshot.EMPTY).isNaN())
        assertNull(couplingBandColor(CouplingSnapshot.EMPTY))
        assertEquals("--", generic(CouplingSnapshot.EMPTY))
    }

    // As in the graphic fields: the last value, without its band colour.
    @Test fun `retained keeps the last value in generic fields`() {
        val s = snap(DisplayState.RETAINED, 4, Band.WARN)
        assertEquals("4", generic(s))
        assertNull(couplingBandColor(s))
        assertEquals("~", estimateMarker(KarooAction.COUPLING, StreamState.Streaming(couplingDataPoint(s)))) // not of now
        assertEquals("", estimateMarker(KarooAction.COUPLING, StreamState.Streaming(couplingDataPoint(snap(DisplayState.CURRENT_CAL, 4, null)))))
    }

    @Test fun `current values print plain signed percent`() {
        assertEquals("5", generic(snap(DisplayState.CURRENT_CAL, 5, null)))
        assertEquals("-3", generic(snap(DisplayState.CURRENT_PERSONAL, -3, Band.NORMAL)))
        assertEquals("0", generic(snap(DisplayState.CURRENT_PERSONAL, 0, Band.NORMAL)))
    }

    @Test fun `state and ftp warning are in the datapoint`() {
        val cal = couplingDataPoint(snap(DisplayState.CURRENT_CAL, 3, null))
        val pers = couplingDataPoint(snap(DisplayState.CURRENT_PERSONAL, 3, Band.NORMAL))
        assertNotEquals(cal, pers)
        val ftp = couplingDataPoint(snap(DisplayState.CURRENT_CAL, 3, null).copy(ftpWarning = true))
        assertNotEquals(cal, ftp)
        assertNotEquals(couplingDataPoint(CouplingSnapshot.EMPTY), couplingDataPoint(snap(DisplayState.RETAINED, 3, null)))
        // NaN values still compare equal, so distinctUntilChanged dedups repeated NO_VALUE
        assertEquals(couplingDataPoint(CouplingSnapshot.EMPTY), couplingDataPoint(CouplingSnapshot.EMPTY))
    }

    @Test fun `personal bands map to colours`() {
        assertEquals(0xFFFFF500.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 5, Band.WARN)))
        assertEquals(0xFFFE581F.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 9, Band.HARD)))
        assertEquals(0xFF60A0FF.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, -5, Band.BETTER)))
        assertNull(couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 1, Band.NORMAL)))
    }

    @Test fun `calibrating has no colour`() {
        val s = snap(DisplayState.CURRENT_CAL, 5, Band.WARN)
        assertEquals(5.0, couplingStreamValue(s), 0.0)
        assertNull(couplingBandColor(s))
    }

    @Test fun `signed format`() {
        assertEquals("4", formatCoupling(4.0))
        assertEquals("-3", formatCoupling(-3.0))
        assertEquals("0", formatCoupling(0.0))
        assertEquals("--", formatCoupling(Double.NaN))
    }

    @Test fun `same percent different state emits different datapoints`() {
        val a = couplingDataPoint(snap(DisplayState.CURRENT_PERSONAL, 5, Band.WARN))
        val b = couplingDataPoint(snap(DisplayState.RETAINED, 5, Band.WARN))
        assert(a != b)
        assertEquals(1.0, a.values[COUPLING_BAND_FIELD]!!, 0.0)
        assertEquals(0.0, b.values[COUPLING_BAND_FIELD]!!, 0.0)
    }

    @Test fun `zone colour only with band code`() {
        assertEquals(false, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_PERSONAL, 1, Band.NORMAL))))
        assertEquals(false, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_CAL, 5, Band.WARN))))
        assertEquals(true, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_PERSONAL, -5, Band.BETTER))))
        assertEquals(0xFF60A0FF.toInt(), couplingColorFromCode(3))
    }
}
