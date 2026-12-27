package com.enderthor.kCustomField.datatype

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisiblePageTest {
    @After fun reset() { VisiblePage.fields.value = null }

    private fun clock() = System.nanoTime() / 1_000_000

    /** Frames drawn while [steps] run over (frames, shown). */
    private fun drawn(shownAtStart: Boolean, hiddenMs: Long, warmUpMs: Long = 0, steps: suspend (MutableStateFlow<String>, MutableStateFlow<Boolean>) -> Unit): List<String> = runBlocking {
        val frames = MutableStateFlow("a")
        val shown = MutableStateFlow(shownAtStart)
        val out = mutableListOf<String>()
        val job = launch { frames.whileShown(shown, hiddenMs, warmUpMs, ::clock).collect { out += it } }
        delay(50)
        steps(frames, shown)
        delay(50)
        job.cancel()
        out
    }

    @Test fun `shown draws every frame`() =
        assertEquals(listOf("a", "b", "c"), drawn(true, 60_000) { f, _ -> f.value = "b"; delay(50); f.value = "c" })

    @Test fun `hidden draws the first frame only, and the newest at once when shown`() =
        assertEquals(listOf("a", "c"), drawn(false, 60_000) { f, s -> f.value = "b"; delay(50); f.value = "c"; delay(50); s.value = true })

    @Test fun `hidden draws the data that follows the first "--"`() =
        assertEquals(listOf("a", "b"), drawn(false, 60_000, warmUpMs = 5_000) { f, _ -> f.value = "b" })

    @Test fun `a page change alone draws nothing`() =
        assertEquals(listOf("a"), drawn(true, 60_000) { _, s -> s.value = false; delay(50); s.value = true })

    @Test fun `hidden still draws from time to time, even with frames arriving faster`() {
        val out = drawn(false, 200) { f, _ -> repeat(12) { f.value = "f$it"; delay(50) } }
        assertTrue("$out", out.size in 3..9) // of 13; loose: real clock
    }

    @Test fun `fields of the page, unknown page shows all, repeated field shown on each of its pages`() = runBlocking {
        assertTrue(VisiblePage.shows("custom-one").first())
        VisiblePage.fields.value = VisiblePage.fieldsOf(listOf("TYPE_EXT::kcustomfield::custom-one", "kcustomfield::hr-one", "TYPE_EXT::ksafe::sos", "TYPE_SPEED_ID"))
        assertEquals(setOf("custom-one", "hr-one"), VisiblePage.fields.value)
        assertTrue(VisiblePage.shows("custom-one").first())
        assertFalse(VisiblePage.shows("custom-two").first())
        VisiblePage.fields.value = VisiblePage.fieldsOf(listOf("TYPE_EXT::kcustomfield::custom-one", "TYPE_EXT::kcustomfield::custom-two"))
        assertTrue(VisiblePage.shows("custom-one").first())
    }
}
