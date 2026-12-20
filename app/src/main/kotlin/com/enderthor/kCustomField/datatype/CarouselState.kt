package com.enderthor.kCustomField.datatype

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** In-memory index/count per carousel; lost on process restart by design. */
object CarouselState {
    const val CAROUSEL_COUNT = 2

    private val indices = List(CAROUSEL_COUNT) { MutableStateFlow(0) }
    private val counts = IntArray(CAROUSEL_COUNT)
    private val lock = Any()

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

    /** Steps only if the index still equals [expected]; makes concurrent auto-advances idempotent. */
    fun stepIf(n: Int, expected: Int, dir: Int) {
        if (n !in 0 until CAROUSEL_COUNT) return
        synchronized(lock) {
            if (indices[n].value == expected) indices[n].value = carouselStep(expected, dir, counts[n])
        }
    }

    internal fun reset() = synchronized(lock) {
        for (i in 0 until CAROUSEL_COUNT) { counts[i] = 0; indices[i].value = 0 }
    }
}
