package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerClassifierTest {
    private fun run(c: PowerClassifier, vararg w: Double?) = w.map { c.classify(it != null, it) }

    @Test fun outdoorTenIdenticalBecomesSuspectAtTenth() {
        val r = run(PowerClassifier(outdoor = true), *Array(10) { if (it % 2 == 0) 187.2 else 186.8 })
        assertEquals(List(9) { PowerClass.DATA } + PowerClass.SUSPECT, r)
    }
    @Test fun indoorNeverSuspect() {
        val r = run(PowerClassifier(outdoor = false), *Array<Double?>(15) { 187.0 })
        assertEquals(List(15) { PowerClass.DATA }, r)
    }
    @Test fun zeroRepeatedIsData() {
        val r = run(PowerClassifier(true), *Array<Double?>(60) { 0.0 })
        assertEquals(List(60) { PowerClass.DATA }, r)
    }
    @Test fun absenceResetsCounter() {
        val c = PowerClassifier(true)
        run(c, *Array<Double?>(9) { 187.0 })
        assertEquals(PowerClass.ABSENT, c.classify(false, null))
        assertEquals(PowerClass.DATA, c.classify(true, 187.0))
    }
    @Test fun suspicionPersistsUntilValueChanges() {
        val c = PowerClassifier(true)
        val r = run(c, *Array<Double?>(45) { 187.0 }) + c.classify(true, 190.0)
        assertEquals(PowerClass.SUSPECT, r[44]); assertEquals(PowerClass.DATA, r[45])
    }
}
