package com.enderthor.kCustomField.datatype

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** In-memory index/count per carousel; lost on process restart by design. */
object CarouselState {
    const val CAROUSEL_COUNT = 2

    private val indices = List(CAROUSEL_COUNT) { MutableStateFlow(0) }
    private val counts = IntArray(CAROUSEL_COUNT)
    private val lock = Any()
    private val lastSwitchMs = LongArray(CAROUSEL_COUNT)

    /**
     * A tap less than this after the last switch (tap or auto-advance) lands on a view that is not on screen yet:
     * a switch takes up to ~1.25 s to show.
     */
    const val TAP_GUARD_MS = 1400L

    fun index(n: Int): StateFlow<Int> = indices[n]

    fun setCount(n: Int, count: Int) {
        if (n !in 0 until CAROUSEL_COUNT) return
        synchronized(lock) {
            counts[n] = count
            indices[n].value = carouselClamp(indices[n].value, count)
        }
    }

    fun step(n: Int, dir: Int) {
        if (n !in 0 until CAROUSEL_COUNT) return
        synchronized(lock) { indices[n].value = carouselStep(indices[n].value, dir, counts[n]) }
    }

    /**
     * Tap: steps forward unless the last switch was under [TAP_GUARD_MS] ago (re-taps were skipping views). Returns whether it stepped.
     */
    fun tap(n: Int, nowMs: Long): Boolean {
        if (n !in 0 until CAROUSEL_COUNT) return false
        synchronized(lock) {
            if (counts[n] == 0) return false // never shown yet: nothing to change
            if (lastSwitchMs[n] != 0L && nowMs - lastSwitchMs[n] in 0 until TAP_GUARD_MS) return false
            lastSwitchMs[n] = nowMs
            indices[n].value = carouselStep(indices[n].value, 1, counts[n])
            return true
        }
    }

    /** Steps only if the index still equals [expected]; makes concurrent auto-advances idempotent. */
    fun stepIf(n: Int, expected: Int, dir: Int, nowMs: Long) {
        if (n !in 0 until CAROUSEL_COUNT) return
        synchronized(lock) {
            if (indices[n].value != expected) return
            indices[n].value = carouselStep(expected, dir, counts[n])
            lastSwitchMs[n] = nowMs
        }
    }

    internal fun reset() = synchronized(lock) {
        for (i in 0 until CAROUSEL_COUNT) { counts[i] = 0; indices[i].value = 0; lastSwitchMs[i] = 0L }
    }
}
