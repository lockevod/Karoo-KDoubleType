package com.enderthor.kCustomField.datatype

import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import org.junit.Assert.assertEquals
import org.junit.Test

// Issue #60: etiquetas de estado y bias de Flight Attendant.
class FAValueTest {
    private fun s(v: Double) = StreamState.Streaming(DataPoint(DataType.Type.SUSPENSION_STATE_FRONT, mapOf(DataType.Field.SINGLE to v)))

    @Test fun suspensionStates() {
        assertEquals("OPEN", formatFAValue(s(0.0), "FA_SUSPENSION_STATE_FRONT"))
        assertEquals("PEDAL", formatFAValue(s(1.0), "FA_SUSPENSION_STATE_REAR"))
        assertEquals("LOCK", formatFAValue(s(2.0), "FA_SUSPENSION_STATE_FRONT"))
        assertEquals("NA", formatFAValue(s(3.0), "FA_SUSPENSION_STATE_FRONT"))
    }

    @Test fun biasIsSignedInteger() {
        assertEquals("+2", formatFAValue(s(2.0), "FA_SUSPENSION_BIAS"))
        assertEquals("0", formatFAValue(s(0.0), "FA_SUSPENSION_BIAS"))
        assertEquals("-1", formatFAValue(s(-1.0), "FA_SUSPENSION_BIAS"))
    }

    @Test fun noDataShowsDashes() {
        assertEquals("--", formatFAValue(StreamState.Searching, "FA_SUSPENSION_BIAS"))
    }

    @Test fun streamingWithoutValueIsNotOpen() {
        val empty = StreamState.Streaming(DataPoint(DataType.Type.SUSPENSION_STATE_FRONT, emptyMap()))
        assertEquals("--", formatFAValue(empty, "FA_SUSPENSION_STATE_FRONT"))
        assertEquals("--", formatFAValue(s(Double.NaN), "FA_SUSPENSION_STATE_FRONT"))
    }

    // El color usa faRawValue: sin dato válido no hay estado (ni fondo verde).
    @Test fun colourInputIsNullWithoutValidValue() {
        assertEquals(null, faRawValue(StreamState.Streaming(DataPoint(DataType.Type.SUSPENSION_STATE_FRONT, emptyMap()))))
        assertEquals(null, faRawValue(s(Double.NaN)))
        assertEquals(null, faRawValue(StreamState.Searching))
        assertEquals(1, faRawValue(s(1.0)))
    }
}
