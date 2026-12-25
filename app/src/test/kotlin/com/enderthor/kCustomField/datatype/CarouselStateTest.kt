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

    @Test fun stepIfMatchingExpectedSteps() {
        CarouselState.setCount(0, 3)
        CarouselState.stepIf(0, 0, 1, 1_000)
        assertEquals(1, CarouselState.index(0).value)
    }

    @Test fun stepIfStaleExpectedDoesNothing() {
        CarouselState.setCount(0, 3)
        CarouselState.stepIf(0, 2, 1, 1_000)
        assertEquals(0, CarouselState.index(0).value)
    }

    @Test fun twoStepIfWithSameExpectedAdvanceOnce() {
        CarouselState.setCount(0, 3)
        CarouselState.stepIf(0, 0, 1, 1_000)
        CarouselState.stepIf(0, 0, 1, 1_000)
        assertEquals(1, CarouselState.index(0).value)
    }

    @Test fun stepIfOutOfRangeIgnored() {
        CarouselState.stepIf(9, 0, 1, 1_000)
        assertEquals(0, CarouselState.index(0).value)
    }

    @Test fun aTapRightAfterAnAutoAdvanceDoesNotSkipTheViewOnItsWay() {
        CarouselState.setCount(0, 3)
        CarouselState.stepIf(0, 0, 1, 10_000)
        assertEquals(false, CarouselState.tap(0, 10_500))
        assertEquals(1, CarouselState.index(0).value)
        assertEquals(true, CarouselState.tap(0, 10_000 + CarouselState.TAP_GUARD_MS))
        assertEquals(2, CarouselState.index(0).value)
    }

    @Test fun autoMsClamps() {
        assertEquals(0L, carouselAutoMs(0))
        assertEquals(0L, carouselAutoMs(-5))
        assertEquals(5000L, carouselAutoMs(100))
        assertEquals(20000L, carouselAutoMs(20000))
    }

    @Test fun firstViewStaysThreeTimesLongerOnlyWhenAsked() {
        assertEquals(30_000L, carouselStayMs(10_000, true, 0, 3))
        assertEquals(30_000L, carouselStayMs(10_000, true, 3, 3)) // stale index, clamped to the first view
        assertEquals(10_000L, carouselStayMs(10_000, true, 1, 3))
        assertEquals(10_000L, carouselStayMs(10_000, false, 0, 3))
    }

    @Test fun retryDelayDoublesAndCaps() {
        assertEquals(Delay.RETRY_SHORT.time, carouselRetryDelayMs(0))
        assertEquals(Delay.RETRY_SHORT.time * 2, carouselRetryDelayMs(1))
        assertEquals(30_000L, carouselRetryDelayMs(50))
    }

    @Test fun anOrderBeforeTheCarouselIsShownDoesNotBlockTheNextOne() {
        assertEquals(false, CarouselState.tap(0, 10_000))
        CarouselState.setCount(0, 3)
        assertEquals(true, CarouselState.tap(0, 10_100))
    }

    @Test fun reTapWithinGuardIsIgnored() {
        CarouselState.setCount(0, 4)
        org.junit.Assert.assertTrue(CarouselState.tap(0, 10_000))
        org.junit.Assert.assertFalse(CarouselState.tap(0, 10_800)) // 0.8 s later: still switching
        assertEquals(1, CarouselState.index(0).value)
        org.junit.Assert.assertTrue(CarouselState.tap(0, 10_000 + CarouselState.TAP_GUARD_MS))
        assertEquals(2, CarouselState.index(0).value)
    }
}
