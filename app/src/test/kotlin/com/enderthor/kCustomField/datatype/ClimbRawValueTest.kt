package com.enderthor.kCustomField.datatype

import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClimbRawValueTest {
    @Test fun emptyPayloadIsMissingNotZero() =
        assertNull(climbRawValue(StreamState.Streaming(DataPoint(DataType.Type.ELEVATION_GRADE, emptyMap())), KarooAction.SLOPE))

    @Test fun realZeroStaysZero() = assertEquals(0.0, climbRawValue(
        StreamState.Streaming(DataPoint(DataType.Type.ELEVATION_GRADE, mapOf(DataType.Field.SINGLE to 0.0))), KarooAction.SLOPE)!!, 0.0)

    @Test fun notStreamingIsMissing() = assertNull(climbRawValue(StreamState.Searching, KarooAction.SLOPE))
}
