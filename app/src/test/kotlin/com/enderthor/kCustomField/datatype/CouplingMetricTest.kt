package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CouplingMetricTest {
    private fun snap(state: DisplayState, p: Int?, band: Band?) =
        CouplingSnapshot.EMPTY.copy(state = state, percent = p, band = band)

    @Test fun `no value gives null`() {
        assertNull(couplingStreamValue(CouplingSnapshot.EMPTY))
        assertNull(couplingBandColor(CouplingSnapshot.EMPTY))
    }

    @Test fun `retained keeps value without colour`() {
        val s = snap(DisplayState.RETAINED, 4, Band.WARN)
        assertEquals(4.0, couplingStreamValue(s)!!, 0.0)
        assertNull(couplingBandColor(s))
    }

    @Test fun `personal bands map to colours`() {
        assertEquals(0xFFFFF500.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 5, Band.WARN)))
        assertEquals(0xFFFE581F.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 9, Band.HARD)))
        assertEquals(0xFF60A0FF.toInt(), couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, -5, Band.BETTER)))
        assertNull(couplingBandColor(snap(DisplayState.CURRENT_PERSONAL, 1, Band.NORMAL)))
    }

    @Test fun `calibrating has no colour`() {
        val s = snap(DisplayState.CURRENT_CAL, 5, Band.WARN)
        assertEquals(5.0, couplingStreamValue(s)!!, 0.0)
        assertNull(couplingBandColor(s))
    }

    @Test fun `signed format`() {
        assertEquals("+4", formatCoupling(4.0))
        assertEquals("-3", formatCoupling(-3.0))
        assertEquals("0", formatCoupling(0.0))
    }

    @Test fun `same percent different state emits different datapoints`() {
        val a = couplingDataPoint(snap(DisplayState.CURRENT_PERSONAL, 5, Band.WARN))
        val b = couplingDataPoint(snap(DisplayState.RETAINED, 5, Band.WARN))
        assert(a != b)
        assertEquals(1.0, a!!.values[COUPLING_BAND_FIELD]!!, 0.0)
        assertEquals(0.0, b!!.values[COUPLING_BAND_FIELD]!!, 0.0)
    }

    @Test fun `zone colour only with band code`() {
        assertEquals(false, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_PERSONAL, 1, Band.NORMAL))))
        assertEquals(false, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_CAL, 5, Band.WARN))))
        assertEquals(true, couplingHasZoneColor(couplingBandCode(snap(DisplayState.CURRENT_PERSONAL, -5, Band.BETTER))))
        assertEquals(0xFF60A0FF.toInt(), couplingColorFromCode(3))
    }
}
