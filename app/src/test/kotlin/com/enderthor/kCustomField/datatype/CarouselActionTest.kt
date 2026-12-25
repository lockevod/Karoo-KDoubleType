package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.io.File

class CarouselActionTest {
    @Test fun eachActionMovesItsCarousel() {
        assertEquals(listOf(0, 1), CAROUSEL_ACTIONS.map(::carouselForAction))
        assertEquals(listOf(0, 1), CAROUSEL_BONUS.map(::carouselForAction))
        assertEquals(-1, carouselForAction(null)) // our own tap: no action, the extra says which
        assertEquals(-1, carouselForAction("something.else"))
    }

    @Ignore("The carousel is not published in 5.0; it returns in 5.1")
    @Test fun theActionsAreDeclared() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val info = File("src/main/res/xml/extension_info.xml").readText()
        CAROUSEL_ACTIONS.forEach { assertTrue(it, "\"$it\"" in manifest) }
        CAROUSEL_BONUS.forEach { assertTrue(it, "\"$it\"" in info) }
    }
}
