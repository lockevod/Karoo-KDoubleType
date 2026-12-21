package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Test

class CouplingBandsTest {
    @Test fun percentRounding() {
        assertEquals(3, percentOf(0.0349)); assertEquals(4, percentOf(0.035)); assertEquals(-4, percentOf(-0.035))
        assertEquals(6, percentOf(0.06)); assertEquals(7, percentOf(0.07))
        assertEquals(0, percentOf(142.0 / prior(232, 174.0, 185).hrAt(180.0) - 1))
    }
    @Test fun bandsWithS3() {
        assertEquals(Band.NORMAL, bandOf(3, 3)); assertEquals(Band.WARN, bandOf(4, 3)); assertEquals(Band.WARN, bandOf(6, 3))
        assertEquals(Band.HARD, bandOf(7, 3)); assertEquals(Band.BETTER, bandOf(-4, 3)); assertEquals(Band.NORMAL, bandOf(-3, 3))
    }
    @Test fun bandsWithS5() {
        assertEquals(5, bandWidth(listOf(0.01, 0.02)))
        assertEquals(Band.NORMAL, bandOf(5, 5)); assertEquals(Band.WARN, bandOf(6, 5)); assertEquals(Band.WARN, bandOf(10, 5))
        assertEquals(Band.HARD, bandOf(11, 5)); assertEquals(Band.BETTER, bandOf(-6, 5))
    }
    @Test fun bandWidthMinimum() {
        assertEquals(3, bandWidth(listOf(0.0, 0.02, 0.04, 0.02, 0.0)))
    }
    @Test fun windowMean() {
        val w = DWindow(); repeat(60) { w.push(0.02) }; repeat(60) { w.push(null) }
        assertEquals(60, w.count); assertEquals(0.02, w.mean, 1e-12)
        w.push(null); assertEquals(59, w.count)
    }
}
