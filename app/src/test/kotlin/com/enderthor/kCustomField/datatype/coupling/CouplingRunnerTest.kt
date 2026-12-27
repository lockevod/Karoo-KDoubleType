package com.enderthor.kCustomField.datatype.coupling

import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CouplingRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun markersResetTheirTypeAndAreDeleted() {
        val dir = tmp.newFolder()
        File(dir, RESET_OUTDOOR_MARKER).writeText("")
        val resets = mutableListOf<Boolean>()
        consumeResetMarkers(dir) { resets += it; true }
        assertEquals(listOf(false), resets)
        assertFalse(File(dir, RESET_OUTDOOR_MARKER).exists())

        consumeResetMarkers(dir) { resets += it; true }
        assertEquals(listOf(false), resets) // consumed once

        File(dir, RESET_INDOOR_MARKER).writeText("")
        File(dir, RESET_OUTDOOR_MARKER).writeText("")
        consumeResetMarkers(dir) { resets += it; true }
        assertEquals(listOf(false, true, false), resets)
    }

    @Test fun failedResetKeepsTheMarker() {
        val dir = tmp.newFolder()
        File(dir, RESET_INDOOR_MARKER).writeText("")
        consumeResetMarkers(dir) { false }
        assertTrue(File(dir, RESET_INDOOR_MARKER).exists())
    }

    @Test fun rideStatesMapToKinds() {
        assertEquals(RideKind.IDLE, rideKindOf(RideState.Idle))
        assertEquals(RideKind.RECORDING, rideKindOf(RideState.Recording))
        assertEquals(RideKind.PAUSED, rideKindOf(RideState.Paused(auto = true)))
    }

    @Test fun errorsBackOffFromOneSecondToThirty() {
        val b = RetryBackoff()
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L), (0..6).map { b.nextDelayMs(timedOut = false) })
    }

    // A silent sensor: three fast retries (a stalled working sensor recovers well inside 30 s), then 2..60 s.
    @Test fun silentStreamBacksOffAfterThreeTimeouts() {
        val b = RetryBackoff()
        assertEquals(
            listOf(1000L, 1000L, 1000L, 2000L, 4000L, 8000L, 16000L, 32000L, 60000L, 60000L),
            (0..9).map { b.nextDelayMs(timedOut = true) },
        )
        b.onEmit()
        assertEquals(1000L, b.nextDelayMs(timedOut = true))
    }

    @Test fun timeoutRetriesAfterOneSecondWithoutGrowing() {
        val b = RetryBackoff()
        b.nextDelayMs(timedOut = false)
        b.nextDelayMs(timedOut = false)
        assertEquals(1000L, b.nextDelayMs(timedOut = true))
        assertEquals(1000L, b.nextDelayMs(timedOut = true))
        assertEquals(4000L, b.nextDelayMs(timedOut = false)) // timeouts neither add nor clear errors
    }

    @Test fun aCoastingPowerMeterIsAlive() {
        assertTrue(sensorAlive(StreamState.Idle))
        assertTrue(sensorAlive(StreamState.Streaming(DataPoint("p", mapOf(DataType.Field.SINGLE to 0.0)))))
        assertFalse(sensorAlive(StreamState.Searching))
        assertFalse(sensorAlive(StreamState.NotAvailable))
    }

    @Test fun emissionResetsTheErrorCount() {
        val b = RetryBackoff()
        repeat(6) { b.nextDelayMs(timedOut = false) }
        b.onEmit()
        assertEquals(1000L, b.nextDelayMs(timedOut = false))
    }
}
