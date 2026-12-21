package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FtpWarningsTest {
    private fun stats(pedal: Int, below: Int, best20W: Double? = null) = RideFtpStats().apply {
        repeat(below) { onDataTick(100.0, true) }; repeat(pedal - below) { onDataTick(100.0, false) }
        if (best20W != null) { onBreak(); repeat(1200) { onDataTick(best20W, false) } }
    }
    @Test fun highNeedsThreeRides() {
        var s = FtpWarningState(ftp = 200)
        repeat(2) { s = s.onRideClosed(30.0, stats(1000, 800), 200) }; assertFalse(s.high)
        s = s.onRideClosed(30.0, stats(1000, 800), 200); assertTrue(s.high)
        s = s.onRideClosed(30.0, stats(1000, 100), 200); assertFalse(s.high)
    }
    @Test fun coastingDoesNotCount() {
        val st = RideFtpStats().apply { repeat(500) { onDataTick(0.0, true) }; repeat(500) { onDataTick(200.0, false) } }
        var s = FtpWarningState(ftp = 200); repeat(3) { s = s.onRideClosed(30.0, st, 200) }
        assertFalse(s.high)
    }
    @Test fun lowByBestTwentyMinutes() {
        assertTrue(FtpWarningState(ftp = 200).onRideClosed(60.0, stats(10, 0, 230.0), 200).low)
        assertFalse(FtpWarningState(ftp = 200).onRideClosed(60.0, stats(10, 0, 220.0), 200).low)
    }
    @Test fun ftpChangeClearsBoth() {
        val s = FtpWarningState(2, high = true, low = true, ftp = 200).onFtp(220)
        assertFalse(s.high || s.low)
    }
    @Test fun statsStateRoundTripMidWindow() {
        val a = RideFtpStats(); repeat(700) { a.onDataTick(150.0 + it % 7, false) }
        val b = RideFtpStats(a.state())
        repeat(900) { a.onDataTick(210.0, false); b.onDataTick(210.0, false) }
        assertEquals(a.best20, b.best20)
        assertTrue(b.best20 != null)
    }
}
