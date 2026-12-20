package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class CarouselStateTest {
    @Before fun setUp() = CarouselState.reset()

    @Test fun stepWrapsBothWays() {
        CarouselState.setCount(0, 3)
        CarouselState.step(0, -1)
        assertEquals(2, CarouselState.index(0).value)
        CarouselState.step(0, 1)
        assertEquals(0, CarouselState.index(0).value)
    }

    @Test fun stepWithCountZeroStaysZero() {
        CarouselState.step(0, 1)
        assertEquals(0, CarouselState.index(0).value)
    }

    @Test fun setCountShrinkClamps() {
        CarouselState.setCount(0, 6)
        repeat(4) { CarouselState.step(0, 1) }
        assertEquals(4, CarouselState.index(0).value)
        CarouselState.setCount(0, 3)
        assertEquals(1, CarouselState.index(0).value)
    }

    @Test fun carouselsAreIndependent() {
        CarouselState.setCount(0, 3)
        CarouselState.setCount(1, 3)
        CarouselState.step(0, 1)
        assertEquals(1, CarouselState.index(0).value)
        assertEquals(0, CarouselState.index(1).value)
    }

    @Test fun outOfRangeIgnored() {
        CarouselState.setCount(5, 3)
        CarouselState.step(-1, 1)
        CarouselState.step(CarouselState.CAROUSEL_COUNT, 1)
        assertEquals(0, CarouselState.index(0).value)
    }
}
