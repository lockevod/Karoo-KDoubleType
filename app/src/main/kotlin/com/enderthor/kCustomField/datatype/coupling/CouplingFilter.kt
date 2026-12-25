package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.DEAD_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.RESET_AVG_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.TAU_DOWN
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.TAU_UP

/** Asymmetric first-order filter with DEAD_S dead time (spec v11 §3.1). Not thread-safe: engine loop only. */
class CouplingFilter {
    var pEf = 0.0
        private set
    private val buf = DoubleArray(DEAD_S)
    private var head = 0
    var isResetting = false
        private set
    private var resetSum = 0.0
    private var resetCount = 0

    /** One filter step with input x already at the buffer output. */
    fun advance(x: Double) {
        val tau = if (x > pEf) TAU_UP else TAU_DOWN
        pEf += (x - pEf) / tau
    }

    /** P_ef and the whole dead-time buffer set to [value]. */
    fun fill(value: Double) { pEf = value; buf.fill(value); head = 0 }

    fun openFromIdle() { isResetting = false; fill(0.0) }

    fun beginReset() { isResetting = true; resetSum = 0.0; resetCount = 0 }

    /** A data tick (0 W included). Returns true on the tick a reset completes. */
    fun stepData(watts: Double): Boolean {
        if (isResetting) {
            resetSum += watts; resetCount++
            if (resetCount < RESET_AVG_S) return false
            isResetting = false
            fill(resetSum / resetCount)
            return true
        }
        val x = buf[head]
        buf[head] = watts
        head = (head + 1) % DEAD_S
        advance(x)
        return false
    }

    /** n virtual steps of a pause: each pushes 0, pending inputs leave first (spec v11 §3.1). */
    fun pauseSteps(n: Int) {
        require(!isResetting)
        repeat(n) { stepData(0.0) }
    }
}
