package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class CarouselSettingsTest {

    @Test
    fun `filter drops unknown, bell and carousel ids and keeps order`() {
        val ids = listOf("triple-two", "custom-bell", "bogus", "carousel-one", "custom-one")
        assertEquals(listOf("triple-two", "custom-one"), filterCarouselViews(ids))
    }

    @Test
    fun `filter caps at four`() {
        assertEquals(CAROUSEL_ALLOWED_VIEWS.take(4), filterCarouselViews(CAROUSEL_ALLOWED_VIEWS))
        assertEquals(CAROUSEL_MAX_VIEWS, filterCarouselViews(CAROUSEL_ALLOWED_VIEWS).size)
    }

    @Test
    fun `decode tolerates unknown key and missing autoTime`() {
        val json = """[{"index":1,"views":["custom-one"],"extra":true}]"""
        val s = jsonWithUnknownKeys.decodeFromString<List<CarouselSettings>>(json).single()
        assertEquals(1, s.index)
        assertEquals(listOf("custom-one"), s.views)
        assertEquals(RollingTime("ZERO", "0", 0L), s.autoTime)
        assertEquals(false, s.isextratime)
    }
}
