package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Test

class CarouselContentsTest {
    private val d = List(6) { i -> DoubleFieldSettings(i, DoubleFieldType(KarooAction.SPEED), DoubleFieldType(if (i == 4) KarooAction.HR else KarooAction.SLOPE)) }
    private val s = CarouselSources(
        double = d,
        rolling = listOf(OneFieldSettings(0, secondfield = OneFieldType(KarooAction.CADENCE, isactive = true))),
        powerHr = PowerHrSettings(),
    )

    @Test fun verticalReadsTheSecondHalfOfTheDoubleList() =
        assertEquals(listOf(KarooAction.SPEED, KarooAction.HR), carouselViewMetrics("vertical-two", s))

    @Test fun rollingSkipsInactiveFields() =
        assertEquals(listOf(KarooAction.HR, KarooAction.CADENCE), carouselViewMetrics("rolling-one", s))

    @Test fun hrStartsWithHeartRate() = assertEquals(KarooAction.HR, carouselViewMetrics("hr-one", s).first())

    @Test fun missingSettingsGiveNothing() = assertEquals(emptyList<KarooAction>(), carouselViewMetrics("triple-one", s))

    @Test fun sizes() {
        org.junit.Assert.assertTrue(carouselViewIsLarge("sextuple-two") && carouselViewIsLarge("power-one") && carouselViewIsLarge("climbprofile-one"))
        org.junit.Assert.assertFalse(carouselViewIsLarge("triple-three") || carouselViewIsLarge("vertical-one") || carouselViewIsLarge("rolling-one"))
        org.junit.Assert.assertTrue(carouselMixesSizes(listOf("custom-one", "hr-one")))
        org.junit.Assert.assertFalse(carouselMixesSizes(listOf("custom-one", "triple-one")))
    }
}
