package com.enderthor.kCustomField.datatype

import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys

class EmptyMetricTest {

    private fun streaming(type: String, values: Map<String, Double>) =
        StreamState.Streaming(DataPoint(type, values))

    @Test fun notAvailableIsEmpty() =
        assertTrue(isEmptyMetric(StreamState.NotAvailable, KarooAction.DISTANCE_REMAIN))

    @Test fun idleIsEmpty() = assertTrue(isEmptyMetric(StreamState.Idle, KarooAction.HR))

    @Test fun searchingIsNotEmpty() = assertFalse(isEmptyMetric(StreamState.Searching, KarooAction.HR))

    @Test fun nullIsNotEmpty() = assertFalse(isEmptyMetric(null, KarooAction.HR))

    @Test fun streamingWithKeyIsNotEmpty() = assertFalse(
        isEmptyMetric(
            streaming(DataType.Type.DISTANCE_TO_DESTINATION, mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 1234.0)),
            KarooAction.DISTANCE_REMAIN
        )
    )

    // Desnivel restante 0 es real (pasada la última subida); la distancia 0 no (issue #54, abajo).
    @Test fun zeroWithKeyIsNotEmpty() = assertFalse(
        isEmptyMetric(
            streaming(DataType.Type.ELEVATION_REMAINING, mapOf(DataType.Field.ASCENT_REMAINING to 0.0)),
            KarooAction.ELEV_REMAIN
        )
    )

    @Test fun streamingMissingOptionalKeyIsEmpty() {
        assertTrue(
            isEmptyMetric(
                streaming(DataType.Type.DISTANCE_TO_DESTINATION, mapOf(DataType.Field.ON_ROUTE to 0.0)),
                KarooAction.DISTANCE_REMAIN
            )
        )
        assertTrue(
            isEmptyMetric(
                streaming(DataType.Type.ELEVATION_REMAINING, mapOf(DataType.Field.ON_ROUTE to 0.0)),
                KarooAction.ELEV_REMAIN
            )
        )
    }

    @Test fun elevRemainWithKeyIsNotEmpty() = assertFalse(
        isEmptyMetric(
            streaming(DataType.Type.ELEVATION_REMAINING, mapOf(DataType.Field.ASCENT_REMAINING to 250.0)),
            KarooAction.ELEV_REMAIN
        )
    )

    @Test fun timeToDestStreamingMissingKeyIsEmpty() = assertTrue(
        isEmptyMetric(
            streaming(DataType.Type.TIME_TO_DESTINATION, mapOf(DataType.Field.SINGLE to 600.0)),
            KarooAction.TIMETODEST
        )
    )

    @Test fun timeToDestWithKeyIsNotEmpty() = assertFalse(
        isEmptyMetric(
            streaming(DataType.Type.TIME_TO_DESTINATION, mapOf(DataType.Field.TIME_TO_DESTINATION to 600.0)),
            KarooAction.TIMETODEST
        )
    )

    @Test fun streamingOtherTypeIsNotEmpty() = assertFalse(
        isEmptyMetric(streaming(DataType.Type.HEART_RATE, mapOf(DataType.Field.SINGLE to 140.0)), KarooAction.HR)
    )

    @Test fun visibleIndicesOffReturnsAll() =
        assertEquals(listOf(0, 1), visibleIndices(false, listOf(false, true), 1))

    @Test fun visibleIndicesHidesEmpty() =
        assertEquals(listOf(0, 2), visibleIndices(true, listOf(false, true, false), 1))

    @Test fun visibleIndicesAllEmptyReturnsAll() =
        assertEquals(listOf(0, 1), visibleIndices(true, listOf(true, true), 1))

    @Test fun visibleIndicesRespectsMin() {
        assertEquals(listOf(0, 1), visibleIndices(true, listOf(false, true), 2))
        assertEquals(listOf(0, 1, 2), visibleIndices(true, listOf(false, true, true), 2))
    }

    @Test fun oldDoubleSettingsDecodeHideEmptyFalse() = assertFalse(
        jsonWithUnknownKeys.decodeFromString<DoubleFieldSettings>("""{"index":1,"ishorizontal":true}""").hideEmpty
    )

    @Test fun oldTripleSettingsDecodeHideEmptyFalse() = assertFalse(
        jsonWithUnknownKeys.decodeFromString<TripleFieldSettings>("""{"index":1,"ishorizontal":true}""").hideEmpty
    )

    // Issue #54: sin ruta el Karoo manda la distancia/tiempo restante con valor 0, no sin clave.
    @Test fun zeroDistanceRemainingWithoutRouteIsEmpty() {
        val zero = StreamState.Streaming(DataPoint(DataType.Type.DISTANCE_TO_DESTINATION,
            mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 0.0)))
        assertTrue(isEmptyMetric(zero, KarooAction.DISTANCE_REMAIN))
    }
}
