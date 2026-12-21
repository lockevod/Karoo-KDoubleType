package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.Band
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import io.hammerhead.karooext.models.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerHrLayoutTest {
    private val z = listOf(
        UserProfile.Zone(0, 100), UserProfile.Zone(101, 200), UserProfile.Zone(201, 300), UserProfile.Zone(301, 2000),
    )

    private fun snap(state: DisplayState, p: Int?, band: Band?) =
        CouplingSnapshot.EMPTY.copy(state = state, percent = p, band = band)

    @Test fun `marker sits inside its zone segment`() {
        assertEquals(0.0f, markerFraction(0.0, z)!!, 1e-6f)
        assertEquals(0.125f, markerFraction(50.0, z)!!, 1e-6f)
        assertEquals((2 + 0.5f) / 4, markerFraction(250.5, z)!!, 1e-6f)
    }

    @Test fun `marker clamps at both ends and is absent without value or zones`() {
        assertEquals(1.0f, markerFraction(5000.0, z)!!, 1e-6f)
        assertEquals(0.0f, markerFraction(-10.0, z)!!, 1e-6f)
        assertNull(markerFraction(null, z))
        assertNull(markerFraction(150.0, emptyList()))
    }

    @Test fun `value in a gap between zones belongs to the lower zone`() {
        assertEquals(0, zoneIndexOf(100.5, z))
        assertEquals(1, zoneIndexOf(101.0, z))
    }

    @Test fun `coupling text`() {
        assertEquals("+3%", couplingText(snap(DisplayState.CURRENT_PERSONAL, 3, Band.NORMAL)))
        assertEquals("~+3%", couplingText(snap(DisplayState.CURRENT_CAL, 3, null)))
        assertEquals("-4%", couplingText(snap(DisplayState.RETAINED, -4, null)))
        assertEquals("0%", couplingText(snap(DisplayState.CURRENT_PERSONAL, 0, Band.NORMAL)))
        assertEquals("--", couplingText(CouplingSnapshot.EMPTY))
    }

    @Test fun `ftp warning suffix`() {
        assertEquals("+3%", couplingText(snap(DisplayState.CURRENT_PERSONAL, 3, Band.NORMAL).copy(ftpWarning = true)))
        assertEquals("Coupling FTP?".uppercase(), couplingLabel(snap(DisplayState.CURRENT_PERSONAL, 3, Band.NORMAL).copy(ftpWarning = true)).uppercase())
        assertEquals("~+3%", couplingText(snap(DisplayState.CURRENT_CAL, 3, null).copy(ftpWarning = true)))
        assertEquals("--", couplingText(CouplingSnapshot.EMPTY.copy(ftpWarning = true)))
        assertEquals(KarooAction.COUPLING.label, couplingLabel(CouplingSnapshot.EMPTY))
    }

    @Test fun `marker offset never throws in a bar narrower than the marker`() {
        assertEquals(0f, markerOffset(0.5f, 2f, 3f), 1e-6f)
        assertEquals(0f, markerOffset(1f, 1f, 3f), 1e-6f)
        assertEquals(97f, markerOffset(1f, 100f, 3f), 1e-6f)
        assertEquals(48.5f, markerOffset(0.5f, 100f, 3f), 1e-6f)
    }

    @Test fun `coupling colour`() {
        assertEquals(COUPLING_RETAINED_COLOR, couplingColor(snap(DisplayState.RETAINED, 5, null)))
        assertEquals(0xFFFE581F.toInt(), couplingColor(snap(DisplayState.CURRENT_PERSONAL, 9, Band.HARD)))
        assertNull(couplingColor(snap(DisplayState.CURRENT_PERSONAL, 1, Band.NORMAL)))
        assertNull(couplingColor(snap(DisplayState.CURRENT_CAL, 9, Band.HARD)))
        assertNull(couplingColor(CouplingSnapshot.EMPTY))
    }

    @Test fun `secondaries by height`() {
        assertEquals(2, secondaryCount(139))
        assertEquals(3, secondaryCount(140))
    }

    @Test fun `secondary text`() {
        assertEquals("--", secondaryText(KarooAction.POWER30s, null))
        assertEquals("238", secondaryText(KarooAction.POWER30s, 237.6))
        assertEquals("0.85", secondaryText(KarooAction.IF, 0.853))
    }

    @Test fun `coupling value is read by key, not map order`() {
        val dp = io.hammerhead.karooext.models.DataPoint(
            "COUPLING",
            mapOf(COUPLING_BAND_FIELD to 2.0, io.hammerhead.karooext.models.DataType.Field.SINGLE to 7.0),
        )
        val v = convertValue(io.hammerhead.karooext.models.StreamState.Streaming(dp), "none",
            UserProfile.PreferredUnit.UnitType.METRIC, KarooAction.COUPLING.action)
        assertEquals(7.0, v, 0.0)
    }

    @Test fun `main font fits the row and grows with height`() {
        val narrow = mainFontSp(150f, 60f, 4, 1, 12f)
        assertTrue(4 * CONDENSED_DIGIT_EM * narrow + 2 * 0.6f * 12f + 4f <= 150f + 0.01f)
        assertTrue(mainFontSp(400f, 70f, 3, 3, 14f) > mainFontSp(400f, 40f, 3, 3, 14f))
        assertEquals(16f, mainFontSp(20f, 20f, 4, 1, 12f), 0f)
    }

    @Test fun `wide low slot and current segment`() {
        assertTrue(isWideLow(316f, 127f))
        assertTrue(!isWideLow(200f, 200f))
        assertEquals(2, currentSegment(0.45f, 5))
        assertEquals(4, currentSegment(1f, 5))
        assertNull(currentSegment(null, 5))
    }

    @Test fun `w prime battery is green when full and red when empty`() {
        assertEquals(com.enderthor.kCustomField.R.color.zone1, wprimeBatteryColor(100.0))
        assertEquals(com.enderthor.kCustomField.R.color.zone3, wprimeBatteryColor(60.0))
        assertEquals(com.enderthor.kCustomField.R.color.zone6, wprimeBatteryColor(40.0))
        assertEquals(com.enderthor.kCustomField.R.color.zone7, wprimeBatteryColor(10.0))
    }
}
