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

    // Only the slots that can still be read are saved; restoring them gives the same best20 later on.
    @Test fun statsStateKeepsOnlyLiveSlots() {
        val a = RideFtpStats()
        repeat(700) { a.onDataTick(150.0 + it % 7, false) }
        assertEquals(700, a.state().ring.size)
        repeat(800) { a.onDataTick(180.0 + it % 11, false) } // wrapped: 1500 contiguous
        assertEquals(1200, a.state().ring.size)
        val wrapped = RideFtpStats(a.state())
        a.onBreak()
        assertEquals(0, a.state().ring.size)
        repeat(300) { a.onDataTick(240.0 + it % 5, false) }
        assertEquals(300, a.state().ring.size)
        val afterBreak = RideFtpStats(a.state())
        repeat(1000) { a.onDataTick(250.0 + it % 13, false); afterBreak.onDataTick(250.0 + it % 13, false) }
        assertEquals(a.best20, afterBreak.best20)

        val ref = RideFtpStats()
        repeat(700) { ref.onDataTick(150.0 + it % 7, false) }
        repeat(800) { ref.onDataTick(180.0 + it % 11, false) }
        repeat(900) { ref.onDataTick(300.0 - it % 17, false); wrapped.onDataTick(300.0 - it % 17, false) }
        assertEquals(ref.best20, wrapped.best20)
    }

    // No pedalling data at all (no power meter): neither the high streak nor the low flag move.
    @Test fun noPowerDataLeavesWarningsUntouched() {
        val active = FtpWarningState(highStreak = 2, high = false, low = true, ftp = 200)
        assertEquals(active, active.onRideClosed(30.0, RideFtpStats(), 200))
        val high = FtpWarningState(highStreak = 3, high = true, ftp = 200)
        assertEquals(high, high.onRideClosed(30.0, RideFtpStats().apply { repeat(1500) { onDataTick(0.0, true) } }, 200))
    }
}
