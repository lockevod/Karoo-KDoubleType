package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Test

class CarouselIndexTest {

    @Test
    fun `next advances and wraps to the start`() {
        assertEquals(1, carouselStep(0, 1, 3))
        assertEquals(0, carouselStep(2, 1, 3))
    }

    @Test
    fun `previous goes back and wraps to the end`() {
        assertEquals(1, carouselStep(2, -1, 3))
        assertEquals(2, carouselStep(0, -1, 3))
    }

    @Test
    fun `size one stays at zero`() {
        assertEquals(0, carouselStep(0, 1, 1))
        assertEquals(0, carouselStep(0, -1, 1))
    }

    @Test
    fun `empty list gives zero`() {
        assertEquals(0, carouselStep(0, 1, 0))
        assertEquals(0, carouselStep(3, -1, 0))
        assertEquals(0, carouselClamp(4, 0))
    }

    @Test
    fun `clamp brings a stale index into range after shrinking`() {
        assertEquals(2, carouselClamp(5, 3))
        assertEquals(1, carouselClamp(1, 3))
    }

    @Test
    fun `negative index stays in range`() {
        assertEquals(2, carouselClamp(-1, 3))
        assertEquals(0, carouselStep(-2, -1, 3))
        assertEquals(0, carouselStep(-1, 1, 3))
    }
}
