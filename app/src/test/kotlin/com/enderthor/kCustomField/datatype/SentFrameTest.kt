package com.enderthor.kCustomField.datatype

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentFrameTest {
    private var time = 1_000L
    private val sent = SentFrame { time }
    private fun frame(text: String) = text.toByteArray()

    @Test
    fun `the first frame and a different one are new`() {
        assertTrue(sent.isNew(frame("25")))
        assertTrue(sent.isNew(frame("26")))
    }

    @Test
    fun `the same frame is not sent again`() {
        assertTrue(sent.isNew(frame("25")))
        time += 1_000
        assertFalse(sent.isNew(frame("25")))
        assertTrue(sent.isNew(frame("26")))
        assertTrue(sent.isNew(frame("25")))
    }

    @Test
    fun `the same frame is sent again every KEEP_MS, counted from the last one sent`() {
        assertTrue(sent.isNew(frame("25")))
        time += SentFrame.KEEP_MS - 1
        assertFalse(sent.isNew(frame("25")))
        time += 1
        assertTrue(sent.isNew(frame("25")))
        time += SentFrame.KEEP_MS - 1
        assertFalse(sent.isNew(frame("25")))
    }

    @Test
    fun `after forget the same frame is new`() {
        assertTrue(sent.isNew(frame("25")))
        sent.forget()
        assertTrue(sent.isNew(frame("25")))
        assertFalse(sent.isNew(frame("25")))
    }

    @Test
    fun `a frame that cannot be compared is always new`() {
        assertTrue(sent.isNew(null))
        assertTrue(sent.isNew(null))
        assertTrue(sent.isNew(frame("25")))
        assertTrue(sent.isNew(null))
        assertTrue(sent.isNew(frame("25")))
    }
}
