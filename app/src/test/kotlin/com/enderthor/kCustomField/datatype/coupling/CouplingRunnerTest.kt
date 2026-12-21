package com.enderthor.kCustomField.datatype.coupling

import io.hammerhead.karooext.models.RideState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        consumeResetMarkers(dir) { resets += it }
        assertEquals(listOf(false), resets)
        assertFalse(File(dir, RESET_OUTDOOR_MARKER).exists())

        consumeResetMarkers(dir) { resets += it }
        assertEquals(listOf(false), resets) // consumed once

        File(dir, RESET_INDOOR_MARKER).writeText("")
        File(dir, RESET_OUTDOOR_MARKER).writeText("")
        consumeResetMarkers(dir) { resets += it }
        assertEquals(listOf(false, true, false), resets)
    }

    @Test fun rideStatesMapToKinds() {
        assertEquals(RideKind.IDLE, rideKindOf(RideState.Idle))
        assertEquals(RideKind.RECORDING, rideKindOf(RideState.Recording))
        assertEquals(RideKind.PAUSED, rideKindOf(RideState.Paused(auto = true)))
    }

    @Test fun retryDelayDoublesFromOneSecondToThirty() {
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L), (0L..6L).map { couplingRetryDelayMs(it) })
    }
}
