package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingEngineTest {
    private class FakeStore : CouplingStorePort {
        data class Close(val cp: Checkpoint, val summary: RideSummary?, val warnings: FtpWarningState)
        val hist = mutableMapOf(true to mutableListOf<RideSummary>(), false to mutableListOf())
        val warn = mutableMapOf(true to FtpWarningState(), false to FtpWarningState())
        var pending: Checkpoint? = null
        var failWrites = false
        val checkpoints = mutableListOf<Checkpoint>()
        val closes = mutableListOf<Close>()
        override fun history(indoor: Boolean) = hist.getValue(indoor).toList()
        override fun ftpWarnings(indoor: Boolean) = warn.getValue(indoor)
        override fun bandMi(indoor: Boolean) = emptyList<Double>()
        override fun closeLeftovers() { pending?.let { close(it) } }
        override fun writeCheckpoint(cp: Checkpoint) {
            if (failWrites) throw IllegalStateException("store down")
            checkpoints += cp; pending = cp
        }
        val warnWrites = mutableListOf<Pair<Boolean, FtpWarningState>>()
        override fun writeFtpWarnings(indoor: Boolean, state: FtpWarningState) { warnWrites += indoor to state; warn[indoor] = state }
        override fun close(cp: Checkpoint) {
            if (failWrites) throw IllegalStateException("store down")
            val summary = rideSummaryOf(cp)
            val warnings = warn.getValue(cp.indoor).withRide(cp)
            closes += Close(cp, summary, warnings)
            summary?.let { hist.getValue(cp.indoor).add(0, it) }
            warn[cp.indoor] = warnings
            pending = null
        }
    }

    private val civil = 1_700_000_000_000L
    private val store = FakeStore()
    private var sid = 0
    private val engine = CouplingEngine(store, { civil }, { "s${++sid}" })
    private val profile = EngineProfile(232, 185, 50, listOf(110, 130, 150, 174, 185))
    private val line = prior(232, 174.0, 185)
    private var clock = 0L
    private var nowMs = 0L

    private fun start(fromIdle: Boolean = true, indoor: Boolean = true, p: EngineProfile = profile) {
        engine.onStart(0)
        engine.onProfile(p)
        engine.onRideProfile("rp", indoor)
        if (fromIdle) engine.onRideState(RideKind.IDLE, 0)
        engine.onRideState(RideKind.RECORDING, 0)
    }

    /** Each second t: events at t, then advanceTo(t + 0.5 s). The grid tick at t runs on the event call and reads the t−1 event. */
    private fun ride(seconds: Int, watts: Double?, bpm: Double? = 142.0) = repeat(seconds) {
        val t = clock * 1000
        engine.onPower(watts, t); engine.onHr(bpm, t); engine.advanceTo(t + 500)
        nowMs = t + 500; clock++
    }

    /** Pause of exactly [seconds] (that many grid instants), fresh events at the resume instant. */
    private fun pause(seconds: Int, watts: Double = 200.0) {
        engine.onRideState(RideKind.PAUSED, nowMs)
        nowMs += seconds * 1000L; clock += seconds
        engine.onPower(watts, nowMs); engine.onHr(142.0, nowMs)
        engine.onRideState(RideKind.RECORDING, nowMs)
    }

    private fun summary(x: Double, y: Double) =
        RideSummary(1800.0, x, y, 1800.0 * 900, line.b * 1800 * 900, 0.0, 232, civil, "h")

    @Test fun warmUpFromIdle() {
        start()
        ride(209, 200.0) // ticks 1..208
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        assertEquals(29, engine.validSamples)
        ride(1, 200.0) // tick 209: 30th valid sample (180..209)
        val f = CouplingFilter().apply { openFromIdle() }
        var sum = 0.0
        for (k in 1..209) { f.stepData(200.0); if (k >= 180) sum += 142.0 / line.hrAt(f.pEf) - 1 }
        assertEquals(DisplayState.CURRENT_CAL, engine.snapshot.state)
        assertEquals(percentOf(sum / 30), engine.snapshot.percent)
        assertNull(engine.snapshot.band)
    }

    @Test fun midRideStartBlocks180s() {
        start(fromIdle = false)
        ride(31, 200.0) // reset completes at tick 30
        assertEquals(200.0, engine.filterValue, 0.0)
        ride(149, 200.0) // ticks 31..179: reset block ends at 120, warm-up still on
        assertEquals(0, engine.validSamples)
        ride(1, 200.0) // tick 180
        assertEquals(1, engine.validSamples)
    }

    @Test fun searchingShortNoReset() {
        start()
        ride(301, 200.0)
        ride(1, null) // tick 301 reads the last 200 W event
        val f = engine.filterValue
        val v = engine.validSamples
        ride(20, null) // ticks 302..321 absent
        assertEquals(f, engine.filterValue, 0.0)
        assertEquals(v, engine.validSamples)
        ride(2, 200.0) // tick 322 absent (21 s gap), tick 323 data, no reset
        assertEquals(v + 1, engine.validSamples)
    }

    @Test fun searchingLongResets() {
        start()
        ride(301, 200.0)
        ride(61, null) // tick 301 data, ticks 302..361 absent (60 s)
        ride(1, 200.0) // data returns at 362 s; tick 362 still absent
        val v = engine.validSamples
        ride(119, 200.0) // ticks 363..481: reset 363..392, block until 482
        assertEquals(200.0, engine.filterValue, 0.0)
        assertEquals(v, engine.validSamples)
        ride(1, 200.0) // tick 482 = 120 s after the data returned
        assertEquals(v + 1, engine.validSamples)
    }

    /** Not pedalling: Idle, as the Karoo reports a power meter on the road, or 0 W, as the simulator does. */
    private fun coast(seconds: Int, zeroWatts: Boolean) = repeat(seconds) {
        val t = clock * 1000
        if (zeroWatts) engine.onPower(0.0, t) else engine.onPower(null, t, idle = true)
        engine.onHr(142.0, t); engine.advanceTo(t + 500)
        nowMs = t + 500; clock++
    }

    private fun longCoast(zeroWatts: Boolean) {
        start()
        ride(301, 200.0)
        val f = engine.filterValue
        coast(61, zeroWatts) // tick 301 data, ticks 302..361 coasting
        ride(1, 200.0) // tick 362 still coasting
        assertEquals(f, engine.filterValue, 1.0)
        val v = engine.validSamples
        ride(60, 200.0) // ticks 363..422: pedalling again, blocked for 60 s
        assertEquals(v, engine.validSamples)
        assertTrue(engine.filterValue > f && engine.filterValue < 200.0) // went on from where it was: no reset (that gives 200.0)
        ride(1, 200.0) // tick 423
        assertEquals(v + 1, engine.validSamples)
    }

    private fun shortCoast(zeroWatts: Boolean) {
        start()
        ride(301, 200.0)
        val f = engine.filterValue
        coast(21, zeroWatts) // ticks 302..321 coasting
        assertEquals(f, engine.filterValue, 1.0) // waits (tick 301 was still a step)
        val v = engine.validSamples
        ride(2, 200.0) // tick 322 coasting, tick 323 data: valid at once
        assertEquals(v + 1, engine.validSamples)
    }

    @Test fun longCoastingAsIdleKeepsTheFilterAndBlocksSixtySeconds() = longCoast(zeroWatts = false)
    @Test fun longCoastingAsZeroWattsKeepsTheFilterAndBlocksSixtySeconds() = longCoast(zeroWatts = true)
    @Test fun shortCoastingAsIdleDoesNotBlock() = shortCoast(zeroWatts = false)
    @Test fun shortCoastingAsZeroWattsDoesNotBlock() = shortCoast(zeroWatts = true)

    @Test fun autoPauseTwentySeconds() {
        start(fromIdle = false) // reset → P_ef exactly 200
        ride(300, 200.0)
        pause(20)
        assertEquals(200.0, engine.filterValue, 0.0) // waits, as when coasting
        val v = engine.validSamples
        ride(1, 200.0)
        assertEquals(v + 1, engine.validSamples)
    }

    @Test fun pauseOver120Resets() {
        start(fromIdle = false)
        ride(300, 200.0)
        val v = engine.validSamples
        pause(121, 100.0)
        ride(31, 100.0) // 30 data ticks of 100 W → reset average
        assertEquals(100.0, engine.filterValue, 0.0)
        assertEquals(v, engine.validSamples)
    }

    @Test fun pausedPublishesRetained() {
        start()
        ride(300, 200.0)
        assertEquals(DisplayState.CURRENT_CAL, engine.snapshot.state)
        val p = engine.snapshot.percent
        val pauseAt = nowMs
        engine.onRideState(RideKind.PAUSED, pauseAt)
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
        assertEquals(p, engine.snapshot.percent)
        assertEquals(pauseAt + 180_000, engine.retainExpiryMono())
        engine.onRetainTimer(pauseAt + 179_999)
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
        engine.onRetainTimer(pauseAt + 180_000)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        assertNull(engine.snapshot.percent)
        assertNull(engine.retainExpiryMono())
    }

    @Test fun catchUpFreshness() {
        start()
        engine.onPower(200.0, 0); engine.onHr(142.0, 0)
        engine.advanceTo(10_500) // ticks 1..3 push 200 (outputs 0), 4..10 absent push nothing
        assertEquals(0.0, engine.filterValue, 0.0)
        engine.onPower(1.0, 10_600); engine.onHr(142.0, 10_600)
        engine.advanceTo(13_500) // ticks 11..13: the three 200 W leave the buffer
        val f = CouplingFilter().apply { openFromIdle(); repeat(3) { stepData(200.0) }; repeat(3) { stepData(1.0) } }
        assertTrue(f.pEf > 0)
        assertEquals(f.pEf, engine.filterValue, 0.0)
    }

    @Test fun hardEffortNeedsTen() {
        start(indoor = false)
        ride(11, 400.0) // ticks 1..10: 9 data + the 10th suspect
        assertNull(engine.hardMarkTick)
        ride(1, 401.0) // tick 11 still reads 400 (suspect)
        assertNull(engine.hardMarkTick)
        ride(1, 401.0) // tick 12 reads 401: 10 data, mean 400.1 > 278.4
        assertEquals(12L, engine.hardMarkTick)
    }

    @Test fun hardBlockLasts20sFromLastExceed() {
        start()
        ride(301, 200.0)
        ride(1, 2000.0) // tick 301 (reads 200)
        val v = engine.validSamples
        ride(29, 200.0) // tick 302 reads 2000: exceed marks 302..311, blocked until 331
        assertEquals(311L, engine.hardMarkTick)
        assertEquals(v, engine.validSamples)
        ride(1, 200.0) // tick 331
        assertEquals(v + 1, engine.validSamples)
    }

    @Test fun restartClosesPending() {
        val acc = SummaryAccumulator().apply { repeat(400) { add(200.0 + it % 7, 140.0 + it % 5) } }
        val cp = Checkpoint(
            "old", true, "rp", line, "calibrating", acc.state(), 0.0, 0,
            RideFtpStats().state(), 232, civil - 3_180_000, civil - 60_000, 1800,
        )
        store.pending = cp
        engine.onStart(0)
        assertEquals(1, store.closes.size)
        assertEquals(cp, store.closes[0].cp)
        assertEquals(400.0, store.closes[0].summary!!.n, 0.0)
        assertEquals(cp.lastEpochMs, store.closes[0].summary!!.endEpochMs)
        assertNull(store.pending)
        engine.onProfile(profile); engine.onRideProfile("rp", true)
        engine.onRideState(RideKind.RECORDING, 0) // first state seen: mid-ride → reset
        ride(31, 100.0)
        assertEquals(100.0, engine.filterValue, 0.0)
        assertEquals(1, store.closes.size)
    }

    @Test fun checkpointEverySixtySeconds() {
        start()
        ride(125, 200.0) // ticks 1..124
        assertEquals(2, store.checkpoints.size)
        assertEquals(120L, store.checkpoints[1].rideSeconds)
        engine.onRideState(RideKind.PAUSED, nowMs)
        assertEquals(3, store.checkpoints.size)
    }

    @Test fun closeSavesSummaryOnlyIfThreeHundred() {
        start()
        ride(430, 200.0) // ticks 1..429: learn-valid 180..429 = 250
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(1, store.closes.size)
        assertNull(store.closes[0].summary)
        engine.onRideState(RideKind.RECORDING, nowMs)
        ride(580, 200.0) // opens on the first power + HR (430 s); ticks 1..579 of the new session: 400 learn-valid
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(2, store.closes.size)
        assertEquals(400.0, store.closes[1].summary!!.n, 0.0)
        assertNull(store.closes[1].summary!!.mi)
        assertEquals(civil, store.closes[1].summary!!.endEpochMs)
    }

    @Test fun bandOnlyWhenPersonal() {
        store.hist.getValue(true).addAll(listOf(summary(180.0, 150.0), summary(190.0, 152.0)))
        val m = buildModel(store.history(true), 232, 185, 50, line, civil)
        assertTrue(m is ModelResult.Personal)
        start()
        ride(240, 200.0)
        val f = CouplingFilter().apply { openFromIdle() }
        var sum = 0.0
        for (k in 1..239) { f.stepData(200.0); if (k >= 180) sum += 142.0 / m.line.hrAt(f.pEf) - 1 }
        val v = percentOf(sum / 60)
        assertEquals(DisplayState.CURRENT_PERSONAL, engine.snapshot.state)
        assertEquals(v, engine.snapshot.percent)
        assertEquals(bandOf(v, 5), engine.snapshot.band)
        assertNotNull(engine.snapshot.band)
        assertEquals("personal", engine.snapshot.status.indoor.model)
        assertEquals("calibrating", engine.snapshot.status.outdoor.model)
    }

    @Test fun invalidProfile() {
        start(p = profile.copy(ftp = 0))
        repeat(40) {
            ride(10, 200.0)
            assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        }
        assertEquals(0, engine.validSamples)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertTrue(store.closes.isEmpty())
        assertTrue(store.checkpoints.isEmpty())
    }

    @Test fun ftpChangeClearsStoredWarnings() {
        store.warn[true] = FtpWarningState(highStreak = 2, high = false, low = true, ftp = 250)
        start()
        assertTrue(!engine.snapshot.ftpWarning)
        ride(10, 200.0)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(FtpWarningState(0, false, false, 232), store.closes[0].warnings)
    }

    @Test fun ftpChangeWritesClearedWarnings() {
        store.warn[true] = FtpWarningState(highStreak = 2, high = false, low = true, ftp = 250)
        store.warn[false] = FtpWarningState(highStreak = 0, high = false, low = false, ftp = 232)
        engine.onStart(0)
        engine.onProfile(profile)
        assertEquals(listOf(true to FtpWarningState(0, false, false, 232)), store.warnWrites)
    }

    @Test fun startWithOpenSessionIsIgnored() {
        start()
        ride(10, 200.0)
        val other = Checkpoint(
            "old", true, "rp", line, "calibrating", SummaryAccumulator().state(), 0.0, 0,
            RideFtpStats().state(), 232, 1L, 2L, 3L,
        )
        store.pending = other
        engine.onStart(nowMs)
        assertTrue(store.closes.isEmpty())
        assertEquals(other, store.pending)
        ride(1, 200.0)
        assertTrue(store.closes.isEmpty())
    }

    @Test fun pause120KeepsFilterNoReset() {
        start(fromIdle = false)
        ride(300, 200.0)
        pause(120)
        val v = engine.validSamples
        ride(60, 200.0)
        assertEquals(200.0, engine.filterValue, 0.0)
        assertEquals(v, engine.validSamples) // over 30 s without pedalling: 60 s blocked
        ride(1, 200.0)
        assertEquals(v + 1, engine.validSamples)
    }

    // Each under 30 s, together over it: the pause must not hide the stop from the block.
    @Test fun pauseBetweenShortCoastsBlocks() {
        start(fromIdle = false)
        ride(300, 200.0)
        coast(10, zeroWatts = false)
        pause(60)
        val v = engine.validSamples
        ride(30, 200.0)
        assertEquals(200.0, engine.filterValue, 0.0)
        assertEquals(v, engine.validSamples)
    }

    @Test fun longCoastDuringAResetStartsItsAverageAgain() {
        start(fromIdle = false) // resetting
        ride(20, 400.0)
        coast(61, zeroWatts = false)
        ride(31, 100.0) // one coasting tick, then 30 of 100 W
        assertEquals(100.0, engine.filterValue, 0.0)
    }

    @Test fun coastingOverTwoMinutesResets() {
        start(fromIdle = false)
        ride(300, 200.0)
        coast(122, zeroWatts = false)
        ride(31, 100.0)
        assertEquals(100.0, engine.filterValue, 0.0)
    }

    @Test fun almostZeroWattsIsCoasting() {
        start(fromIdle = false)
        ride(300, 200.0)
        ride(21, 4.9E-324)
        assertEquals(200.0, engine.filterValue, 1.0)
    }

    @Test fun shortPausesEachCoveringOneGridInstantGiveThreeSteps() {
        start(fromIdle = false)
        ride(300, 200.0)
        val f = CouplingFilter().apply { fill(200.0) }
        repeat(3) {
            val t0 = (clock - 1) * 1000 // events sit at t0, the grid at t0+k*1000; pausing at +100 ms leaves only one instant in 1.7 s
            engine.onRideState(RideKind.PAUSED, t0 + 100) // 1.7 s pause: only the instant t0+1000 falls inside
            clock += 1
            engine.onPower(200.0, t0 + 1800); engine.onHr(142.0, t0 + 1800)
            engine.onRideState(RideKind.RECORDING, t0 + 1800)
            ride(1, 200.0)
            f.stepData(200.0)
        }
        assertEquals(f.pEf, engine.filterValue, 1e-9)
    }

    @Test fun idleKeepsRetainedSnapshot() {
        start()
        ride(300, 200.0)
        assertEquals(DisplayState.CURRENT_CAL, engine.snapshot.state)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
    }

    @Test fun nullOrZeroHrInvalidatesSample() {
        start()
        ride(300, 200.0)
        for (bad in listOf<Double?>(null, 0.0)) {
            ride(1, 200.0, bad) // this tick still reads the previous (good) HR event
            val v = engine.validSamples
            ride(3, 200.0, bad)
            assertEquals(v, engine.validSamples)
            ride(2, 200.0) // first of these still reads the bad event
            assertEquals(v + 1, engine.validSamples)
        }
    }

    // Max HR 185 in the profile: 190 is still a pulse, 191 and up is the strap misreading.
    @Test fun hrAboveTheRidersMaximumInvalidatesSample() {
        start()
        ride(300, 200.0)
        ride(1, 200.0, 213.0) // this tick still reads the previous (good) HR event
        val v = engine.validSamples
        ride(3, 200.0, 191.0)
        assertEquals(v, engine.validSamples)
        ride(3, 200.0, 190.0) // first of these still reads the bad event
        assertEquals(v + 2, engine.validSamples)
    }

    @Test fun hrLimitFollowsAProfileCorrectedMidRide() {
        start()
        ride(300, 200.0)
        ride(1, 200.0, 200.0)
        val v = engine.validSamples
        ride(3, 200.0, 200.0)
        assertEquals(v, engine.validSamples) // above 185 + 5
        engine.onProfile(profile.copy(maxHr = 200))
        ride(3, 200.0, 200.0)
        assertEquals(v + 3, engine.validSamples)
    }

    @Test fun aNewRideDoesNotShowThePreviousRidesValue() {
        reachCurrent()
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
        engine.onRideState(RideKind.RECORDING, nowMs + 1000)
        engine.onPower(200.0, nowMs + 1000); engine.onHr(142.0, nowMs + 1000)
        assertTrue(engine.sessionOpen)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
    }

    /** Opens from IDLE and rides until the value is current (calibrating). */
    private fun reachCurrent() {
        start()
        ride(240, 200.0)
        assertEquals(DisplayState.CURRENT_CAL, engine.snapshot.state)
    }

    // HOLD_S is measured on the monotonic clock: a pre-pause value is not current right after resume.
    @Test fun holdIsMonotonicAcrossPause() {
        reachCurrent()
        engine.onRideState(RideKind.PAUSED, nowMs)
        nowMs += 100_000; clock += 100
        engine.onPower(200.0, nowMs); engine.onHr(null, nowMs)
        engine.onRideState(RideKind.RECORDING, nowMs)
        ride(1, 200.0, null)
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
    }

    @Test fun pauseStopsCurrentBeforeStorage() {
        reachCurrent()
        store.failWrites = true
        runCatching { engine.onRideState(RideKind.PAUSED, nowMs) }
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
    }

    @Test fun idleStopsCurrentBeforeStorage() {
        reachCurrent()
        store.failWrites = true
        runCatching { engine.onRideState(RideKind.IDLE, nowMs) }
        assertEquals(DisplayState.RETAINED, engine.snapshot.state)
    }

    // Coupling not on the ride profile: no session, no checkpoint, nothing shown.
    @Test fun notNeededOpensNoSession() {
        engine.onNeeded(false, 0)
        start()
        ride(400, 200.0)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        assertEquals(0, engine.validSamples)
        assertTrue(store.checkpoints.isEmpty())
        engine.onRideState(RideKind.PAUSED, nowMs)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertTrue(store.checkpoints.isEmpty())
        assertTrue(store.closes.isEmpty())
    }

    // Needed from the middle of a ride: opened like a process start mid-ride (reset + warm-up from then).
    @Test fun neededMidRideOpensWithResetAndWarmUp() {
        engine.onNeeded(false, 0)
        start()
        ride(100, 300.0)
        engine.onNeeded(true, nowMs) // grid anchored here: one tick per ride() second from now on
        ride(30, 200.0) // reset over the first 30 ticks with data
        assertEquals(200.0, engine.filterValue, 0.0)
        ride(149, 200.0) // ticks 31..179
        assertEquals(0, engine.validSamples)
        ride(1, 200.0) // tick 180 of the session
        assertEquals(1, engine.validSamples)
    }

    // Needed while paused: the session opens (mid-ride) at the resume.
    @Test fun neededWhilePausedOpensAtResume() {
        engine.onNeeded(false, 0)
        start()
        ride(10, 200.0)
        engine.onRideState(RideKind.PAUSED, nowMs)
        engine.onNeeded(true, nowMs)
        assertTrue(store.checkpoints.isEmpty())
        engine.onRideState(RideKind.RECORDING, nowMs)
        ride(179, 200.0)
        assertEquals(0, engine.validSamples)
        ride(1, 200.0) // tick 180 of the session
        assertEquals(1, engine.validSamples)
    }

    // No longer needed mid-ride: one normal close (summary kept at n >= 300) and no value.
    @Test fun notNeededMidRideClosesOnce() {
        start()
        ride(600, 200.0) // learn-valid 180..599 = 420
        assertEquals(DisplayState.CURRENT_CAL, engine.snapshot.state)
        engine.onNeeded(false, nowMs)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        assertNull(engine.retainExpiryMono())
        assertEquals(1, store.closes.size)
        assertNotNull(store.closes[0].summary)
        val cps = store.checkpoints.size
        ride(120, 200.0)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(1, store.closes.size)
        assertEquals(cps, store.checkpoints.size)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
    }

    // No HR strap: no session, no ticker work, no checkpoint, nothing learned or closed.
    @Test fun noHrOpensNoSession() {
        start()
        ride(400, 200.0, null)
        assertFalse(engine.sessionOpen)
        assertEquals(DisplayState.NO_VALUE, engine.snapshot.state)
        assertEquals(0, engine.validSamples)
        assertTrue(store.checkpoints.isEmpty())
        engine.onRideState(RideKind.PAUSED, nowMs)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertTrue(store.checkpoints.isEmpty())
        assertTrue(store.closes.isEmpty())
    }

    // HR first arrives at minute 10: the session opens then, warm-up counted from that moment.
    @Test fun hrAtMinuteTenOpensThen() {
        start()
        ride(600, 200.0, null)
        assertFalse(engine.sessionOpen)
        assertTrue(store.checkpoints.isEmpty())
        ride(180, 200.0) // opens on the first HR value; ticks 1..179 of the session
        assertTrue(engine.sessionOpen)
        assertEquals(0, engine.validSamples)
        assertEquals(2, store.checkpoints.size) // at session ticks 60 and 120 only
        ride(1, 200.0) // tick 180 of the session
        assertEquals(1, engine.validSamples)
    }

    // A ride with no power data (power seen, never pedalling) leaves a standing FTP warning untouched.
    @Test fun rideWithoutPowerDataKeepsWarning() {
        val active = FtpWarningState(highStreak = 3, high = true, ftp = 232)
        store.warn[true] = active
        start()
        ride(1500, 0.0)
        engine.onRideState(RideKind.IDLE, nowMs)
        assertEquals(1, store.closes.size)
        assertEquals(active, store.warn[true])
    }

    // A sample queued when the ride ends must not count as "seen" for the next ride.
    @Test fun staleSamplesAfterIdleDoNotOpenNextRide() {
        start()
        ride(10, 200.0)
        engine.onRideState(RideKind.IDLE, nowMs)
        engine.onHr(140.0, nowMs); engine.onPower(200.0, nowMs) // late samples of the ended ride
        engine.onRideState(RideKind.RECORDING, nowMs)
        ride(300, null) // HR only in the new ride
        assertFalse(engine.sessionOpen)
        engine.onRideState(RideKind.IDLE, nowMs)
        engine.onHr(140.0, nowMs)
        engine.onRideState(RideKind.RECORDING, nowMs)
        ride(300, 200.0, null) // power only
        assertFalse(engine.sessionOpen)
        assertEquals(1, store.closes.size)
    }
}
