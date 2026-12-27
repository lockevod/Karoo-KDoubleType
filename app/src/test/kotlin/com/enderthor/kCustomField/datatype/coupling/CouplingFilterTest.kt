package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingFilterTest {
    private fun filterAt(p: Double) = CouplingFilter().apply { fill(p) }

    @Test fun filterStepsUp() {
        val f = filterAt(100.0); repeat(60) { f.advance(200.0) }
        assertEquals(163.52, f.pEf, 0.005)
    }
    @Test fun filterStepsDown() {
        val f = filterAt(200.0); repeat(120) { f.advance(100.0) }
        assertEquals(136.63, f.pEf, 0.005)
    }
    @Test fun filterStepsToZero() {
        val f = filterAt(200.0); repeat(20) { f.advance(0.0) }
        assertEquals(169.18, f.pEf, 0.005)
    }
    @Test fun deadTimeThreeTicks() {
        val f = filterAt(200.0)
        repeat(3) { f.stepData(0.0); assertEquals(200.0, f.pEf, 1e-9) }
        f.stepData(0.0)
        assertTrue(f.pEf < 200.0)
    }
    @Test fun coastingTwentyRealTicks() {
        val f = filterAt(200.0); repeat(20) { f.stepData(0.0) }
        assertEquals(173.48, f.pEf, 0.005)
    }
    @Test fun resetUsesThirtySecondAverage() {
        val f = filterAt(50.0); f.beginReset()
        assertTrue(f.isResetting)
        assertFalse(f.stepData(400.0))
        var done = false
        repeat(29) { done = f.stepData(150.0) }
        assertTrue(done); assertFalse(f.isResetting)
        assertEquals(158.333, f.pEf, 0.001)
    }
    @Test fun openFromIdleStartsAtZero() {
        val f = filterAt(250.0); f.openFromIdle()
        assertEquals(0.0, f.pEf, 0.0)
        repeat(3) { f.stepData(200.0) }
        assertEquals(0.0, f.pEf, 0.0)
    }
}
