package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.CHECKPOINT_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.COAST_BLOCK_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.FLOOR_LEARN
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.FLOOR_SHOW
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.GAP_RESET_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.HARD_BLOCK_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.HARD_PCT
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.HARD_WINDOW
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.HOLD_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MAX_CATCHUP_TICKS
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_MI_N
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_SAVE_N
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_WINDOW_SAMPLES
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.PAUSE_RESET_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.RESUME_BLOCK_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.RETAIN_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.SMOOTH_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.STALE_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.WARMUP_S
import kotlinx.serialization.Serializable

enum class RideKind { IDLE, RECORDING, PAUSED }

enum class DisplayState { NO_VALUE, RETAINED, CURRENT_CAL, CURRENT_PERSONAL }

/** [model]: "calibrating" | "personal" | "personal_prior_slope" | "rejected". */
data class TypeStatus(val model: String, val rides: Int, val reason: String?, val ftpHigh: Boolean, val ftpLow: Boolean)

data class EngineStatus(val indoor: TypeStatus, val outdoor: TypeStatus)

data class CouplingSnapshot(
    val state: DisplayState, val percent: Int?, val band: Band?, val ftpWarning: Boolean, val status: EngineStatus,
) {
    companion object {
        private val UNKNOWN = TypeStatus("calibrating", 0, null, false, false)
        val EMPTY = CouplingSnapshot(DisplayState.NO_VALUE, null, null, false, EngineStatus(UNKNOWN, UNKNOWN))
    }
}

data class EngineProfile(val ftp: Int, val maxHr: Int, val restingHr: Int, val hrZoneMax: List<Int>)

@Serializable
data class Checkpoint(
    val sessionId: String, val indoor: Boolean, val rideProfileId: String, val line: Line,
    val modelKind: String, val acc: AccState, val miSum: Double, val miCount: Int,
    val ftpStats: RideFtpStatsState, val ftp: Int, val startEpochMs: Long, val lastEpochMs: Long,
    val rideSeconds: Long,
)

/** The ride's summary for the model history, or null below MIN_SAVE_N learning samples. */
fun rideSummaryOf(cp: Checkpoint): RideSummary? {
    val acc = SummaryAccumulator(cp.acc)
    if (acc.n < MIN_SAVE_N) return null
    val mi = if (cp.modelKind.startsWith("personal") && cp.miCount >= MIN_MI_N) cp.miSum / cp.miCount else null
    return acc.toSummary(cp.ftp, cp.lastEpochMs, cp.sessionId, mi, cp.miCount).capped()
}

interface CouplingStorePort {
    fun history(indoor: Boolean): List<RideSummary>
    fun ftpWarnings(indoor: Boolean): FtpWarningState
    fun bandMi(indoor: Boolean): List<Double>
    /** Closes every saved checkpoint of a session that is not open any more (oldest first). */
    fun closeLeftovers()
    fun writeCheckpoint(cp: Checkpoint)
    /** Persists the FTP warnings of one ride type (only that type changes). */
    fun writeFtpWarnings(indoor: Boolean, state: FtpWarningState)
    /** Saves the ride (summary + FTP evidence, computed from the stored state) and then deletes its checkpoint. */
    fun close(cp: Checkpoint)
}

private const val NONE = Long.MIN_VALUE

private fun kindOf(m: ModelResult) = when (m) {
    is ModelResult.Calibrating -> "calibrating"
    is ModelResult.Personal -> if (m.slopeFromPrior) "personal_prior_slope" else "personal"
    is ModelResult.Rejected -> "rejected"
}

/**
 * Coupling engine (spec v11 §3, §6.2). Not thread-safe: every call must come from one serialized loop.
 * Monotonic times in ms; ride time counted in grid ticks (1 s each, RECORDING only).
 */
class CouplingEngine(
    private val store: CouplingStorePort,
    private val civilNow: () -> Long,
    private val newSessionId: () -> String,
    /** Whether the active ride profile shows Coupling: no session while false (see [onNeeded]). */
    private var needed: Boolean = true,
) {
    @Volatile
    var snapshot: CouplingSnapshot = CouplingSnapshot.EMPTY
        private set

    private var profile: EngineProfile? = null
    private var rideProfileId: String? = null
    private var rideIndoor: Boolean? = null
    private var kind: RideKind? = null
    private var session: Session? = null
    /** RECORDING seen with no session yet (profile or ride profile still unknown): the fromIdle flag to open with. */
    private var pendingOpen: Boolean? = null
    /** Profile invalid at opening: no session until the ride goes back to IDLE. */
    private var inactive = false
    private var lastNow = 0L

    private var lastPower = Double.NaN
    private var lastPowerAt = NONE
    /** The last power event was Idle: the meter is there and the rider is not pedalling. A state, so it does not go stale. */
    private var coasting = false
    private var lastHr = Double.NaN
    private var lastHrAt = NONE
    /** Real power / HR values seen in this ride: no session (ticker, checkpoints) until both are. */
    private var powerSeen = false
    private var hrSeen = false

    private var lastPercent = 0
    private var hasLast = false
    private var retainExpiry = NONE

    /** A session is open: the runner's 1 s ticker runs only then. */
    val sessionOpen: Boolean get() = session != null

    internal val filterValue: Double get() = session?.filter?.pEf ?: 0.0
    internal val validSamples: Int get() = session?.validCount ?: 0
    internal val hardMarkTick: Long? get() = session?.hardMark?.takeIf { it != NONE }

    fun onStart(nowMono: Long) {
        if (session != null) return
        lastNow = nowMono
        store.closeLeftovers()
        refreshStatus()
    }

    fun onProfile(p: EngineProfile) {
        if (p == profile) return
        profile = p
        for (indoor in listOf(true, false)) {
            val stored = store.ftpWarnings(indoor)
            val cleared = if (stored.ftp != p.ftp) stored.onFtp(p.ftp) else stored
            if (cleared != stored) store.writeFtpWarnings(indoor, cleared)
        }
        refreshStatus()
        tryOpen(lastNow)
    }

    fun onRideProfile(id: String, indoor: Boolean) {
        rideProfileId = id
        if (indoor != rideIndoor) { rideIndoor = indoor; refreshStatus() }
        tryOpen(lastNow)
    }

    fun onRideState(kind: RideKind, nowMono: Long) {
        advanceTo(nowMono)
        val prev = this.kind
        if (kind == prev) return
        this.kind = kind
        when (kind) {
            RideKind.RECORDING -> {
                val s = session
                if (s != null) s.resume(nowMono)
                // A pending open keeps its fromIdle across a pause while waiting for sensor data.
                else if (!inactive && needed) { pendingOpen = pendingOpen ?: (prev == RideKind.IDLE); tryOpen(nowMono) }
            }
            // stopCurrent first: a store exception must not leave a CURRENT colour on screen
            RideKind.PAUSED -> {
                stopCurrent(nowMono)
                session?.takeIf { prev == RideKind.RECORDING }?.let { it.pauseStart = nowMono; it.writeCheckpoint() }
            }
            RideKind.IDLE -> {
                stopCurrent(nowMono)
                pendingOpen = null
                inactive = false
                powerSeen = false
                hrSeen = false
                coasting = false
                session?.let { store.close(it.checkpoint()); session = null; refreshStatus() }
            }
        }
    }

    /** [idle]: the stream is Idle, which is how the Karoo reports a power meter while coasting (not a lost sensor). */
    fun onPower(watts: Double?, nowMono: Long, idle: Boolean = false) {
        advanceTo(nowMono)
        if (kind == RideKind.IDLE) return // a sample queued past the ride's end must not count for the next ride
        coasting = idle && watts == null
        lastPower = watts ?: Double.NaN
        lastPowerAt = nowMono
        if (watts != null && !powerSeen) { powerSeen = true; tryOpen(nowMono) }
    }

    fun onHr(bpm: Double?, nowMono: Long) {
        advanceTo(nowMono)
        if (kind == RideKind.IDLE) return
        lastHr = bpm ?: Double.NaN
        lastHrAt = nowMono
        if (bpm != null && !hrSeen) { hrSeen = true; tryOpen(nowMono) }
    }

    /**
     * The ride profile started or stopped showing Coupling. False closes the open session (a normal end:
     * its summary is saved at n >= MIN_SAVE_N) and shows no value; true during a ride opens one as when
     * starting with the ride already in progress (filter reset + warm-up from now).
     */
    fun onNeeded(needed: Boolean, nowMono: Long) {
        advanceTo(nowMono)
        if (needed == this.needed) return
        this.needed = needed
        if (needed) {
            if (kind == RideKind.RECORDING || kind == RideKind.PAUSED) { pendingOpen = false; tryOpen(nowMono) }
            return
        }
        pendingOpen = null
        inactive = false
        expire() // before storage, like IDLE: a store exception must not leave a value on screen
        session?.let { store.close(it.checkpoint()); session = null; refreshStatus() }
    }

    /** Runs every grid tick due up to [nowMono]; more than MAX_CATCHUP_TICKS due → the oldest count as absence. */
    fun advanceTo(nowMono: Long) {
        if (nowMono > lastNow) lastNow = nowMono
        val s = session ?: return
        if (kind != RideKind.RECORDING || s.nextTick > nowMono) return
        val due = (nowMono - s.nextTick) / 1000 + 1
        if (due > MAX_CATCHUP_TICKS) s.skip(due - MAX_CATCHUP_TICKS)
        while (s.nextTick <= nowMono) s.tick()
    }

    fun onRetainTimer(nowMono: Long) {
        advanceTo(nowMono)
        if (retainExpiry != NONE && nowMono >= retainExpiry) expire()
    }

    fun retainExpiryMono(): Long? = retainExpiry.takeIf { it != NONE }

    /** The store's history of a type was reset outside the engine: refresh the published status. */
    fun onHistoryReset() = refreshStatus()

    private fun tryOpen(nowMono: Long) {
        val fromIdle = pendingOpen ?: return
        if (!needed) return
        val p = profile ?: return
        val indoor = rideIndoor ?: return
        if (kind != RideKind.RECORDING) return
        if (!powerSeen || !hrSeen) return
        pendingOpen = null
        if (!profileValid(p.ftp, p.maxHr)) { inactive = true; return }
        val pr = prior(p.ftp, hrThreshold(p.hrZoneMax, p.maxHr), p.maxHr)
        val model = buildModel(store.history(indoor), p.ftp, p.maxHr, p.restingHr, pr, civilNow())
        session = Session(
            newSessionId(), indoor, rideProfileId ?: "", p.ftp, model.line, kindOf(model),
            bandWidth(store.bandMi(indoor)), civilNow(), fromIdle, nowMono,
        )
        expire() // a value kept from the previous ride (or session) must not look like this one's
    }

    private fun refreshStatus() {
        val p = profile
        fun type(indoor: Boolean): TypeStatus {
            val stored = store.ftpWarnings(indoor)
            val w = if (p != null && stored.ftp != p.ftp) stored.onFtp(p.ftp) else stored
            val hist = store.history(indoor)
            if (p == null || !profileValid(p.ftp, p.maxHr)) {
                return TypeStatus("calibrating", hist.size, if (p == null) null else "profile", w.high, w.low)
            }
            val m = buildModel(hist, p.ftp, p.maxHr, p.restingHr, prior(p.ftp, hrThreshold(p.hrZoneMax, p.maxHr), p.maxHr), civilNow())
            return TypeStatus(kindOf(m), hist.size, (m as? ModelResult.Rejected)?.reason, w.high, w.low)
        }
        val status = EngineStatus(type(true), type(false))
        val t = when (rideIndoor) { true -> status.indoor; false -> status.outdoor; null -> null }
        val next = snapshot.copy(status = status, ftpWarning = t != null && (t.ftpHigh || t.ftpLow))
        if (next != snapshot) snapshot = next
    }

    private fun publish(state: DisplayState, percent: Int?, band: Band?) {
        if (snapshot.state == state && snapshot.percent == percent && snapshot.band == band) return
        snapshot = snapshot.copy(state = state, percent = percent, band = band)
    }

    /** No current value at [at]: retain the last one until RETAIN_S after it stopped being current. */
    private fun stopCurrent(at: Long) {
        if (!hasLast) return publish(DisplayState.NO_VALUE, null, null)
        if (retainExpiry == NONE) retainExpiry = at + RETAIN_S * 1000L
        if (at >= retainExpiry) expire() else publish(DisplayState.RETAINED, lastPercent, null)
    }

    private fun expire() {
        hasLast = false
        retainExpiry = NONE
        publish(DisplayState.NO_VALUE, null, null)
    }

    private inner class Session(
        val id: String, val indoor: Boolean, val rideProfileId: String, val ftp: Int,
        val line: Line, val modelKind: String, val bandS: Int, val startEpochMs: Long,
        fromIdle: Boolean, openMono: Long,
    ) {
        val personal = modelKind.startsWith("personal")
        val filter = CouplingFilter().apply { if (fromIdle) openFromIdle() else beginReset() }
        val classifier = PowerClassifier(!indoor)
        val window = DWindow()
        val acc = SummaryAccumulator()
        val ftpStats = RideFtpStats()
        val showFloor = FLOOR_SHOW * ftp
        val learnFloor = FLOOR_LEARN * ftp
        val hardLimit = HARD_PCT * ftp
        /** Above the rider's maximum (+5, as the model check) it is the strap misreading, not a pulse: seen 186-213 bpm for 6 min on a real ride. */
        val hrLimit get() = (profile?.maxHr ?: 230) + 5 // the profile of now: a maximum corrected mid-ride counts at once

        private val hard = DoubleArray(HARD_WINDOW)
        private var hardHead = 0
        private var hardCount = 0
        private var hardSum = 0.0
        var hardMark = NONE
        private var resetEnd = NONE
        private var absentRun = 0L
        private var coastRun = 0L
        private var coastEnd = NONE
        var rideTicks = 0L
        var nextTick = openMono + 1000
        /** Monotonic instant of the last valid sample: HOLD_S is wall time, so a pause counts (spec §3.0). */
        private var lastValidAt = NONE
        var validCount = 0
        private var miSum = 0.0
        private var miCount = 0
        private var sinceCheckpoint = 0L
        var pauseStart = NONE

        fun tick() {
            val t = nextTick
            nextTick += 1000
            rideTicks++
            sinceCheckpoint++

            val w = lastPower
            val fresh = lastPowerAt != NONE && t - lastPowerAt <= STALE_S * 1000L
            // NaN (no Streaming value) or negative power is absence, never data
            val known = classifier.classify(fresh && w >= 0, w) == PowerClass.DATA
            // Coasting, however it is reported (Idle on the road, 0 W in the simulator): the meter is there, so no
            // reset; the filter waits as in a short absence (letting it fall with 0 W read +13..17 % for 2 min after
            // each descent of a real ride) and samples come back COAST_BLOCK_S after a long one.
            val coast = if (known) w < 1.0 else coasting
            val data = known && !coast
            if (data) {
                // Not pedalling for over PAUSE_RESET_S (coasting and pauses add up): the pulse has recovered and the
                // waiting filter means nothing, as after a long pause. A reset caught half-way starts its average again.
                if (absentRun > GAP_RESET_S || coastRun > PAUSE_RESET_S || (coastRun > GAP_RESET_S && filter.isResetting)) beginReset()
                else if (coastRun > GAP_RESET_S) coastEnd = rideTicks
                absentRun = 0
                coastRun = 0
                if (filter.stepData(w)) resetEnd = rideTicks
                pushHard(w)
                ftpStats.onDataTick(w, filter.pEf < showFloor)
            } else if (coast) {
                coastRun++
                if (absentRun <= GAP_RESET_S) absentRun = 0 // the meter is back: scattered gaps must not add up to a reset
                pushHard(0.0)
                ftpStats.onDataTick(0.0, false) // counts as 0 W in the best 20 min, not as pedalling
            } else {
                absentRun++
                ftpStats.onBreak()
            }

            val h = lastHr
            val hrOk = lastHrAt != NONE && t - lastHrAt <= STALE_S * 1000L && h >= 40 && h <= hrLimit // NaN fails
            val p = filter.pEf
            val base = data && hrOk && rideTicks >= WARMUP_S && !filter.isResetting &&
                (resetEnd == NONE || rideTicks - resetEnd >= RESUME_BLOCK_S) &&
                (coastEnd == NONE || rideTicks - coastEnd >= COAST_BLOCK_S) &&
                (hardMark == NONE || rideTicks - hardMark >= HARD_BLOCK_S)
            if (base && p >= learnFloor) acc.add(p, h)
            if (base && p >= showFloor) {
                val d = h / line.hrAt(p) - 1
                window.push(d)
                lastValidAt = t
                validCount++
                if (personal) { miSum += d; miCount++ }
            } else window.push(null)

            val current = window.count >= MIN_WINDOW_SAMPLES && lastValidAt != NONE && t - lastValidAt <= HOLD_S * 1000L
            if (current) {
                lastPercent = percentOf(window.mean)
                hasLast = true
                retainExpiry = NONE
                if (personal) publish(DisplayState.CURRENT_PERSONAL, lastPercent, bandOf(lastPercent, bandS))
                else publish(DisplayState.CURRENT_CAL, lastPercent, null)
            } else stopCurrent(t)

            if (sinceCheckpoint >= CHECKPOINT_S) writeCheckpoint()
        }

        /** [k] overdue ticks beyond the catch-up limit: absence of that duration. */
        fun skip(k: Long) {
            rideTicks += k
            sinceCheckpoint += k
            absentRun += k
            nextTick += k * 1000
            classifier.classify(false, null)
            ftpStats.onBreak()
            repeat(minOf(k, SMOOTH_S.toLong()).toInt()) { window.push(null) }
        }

        fun resume(nowMono: Long) {
            if (pauseStart == NONE) return
            val n = if (nextTick > nowMono) 0 else ((nowMono - nextTick) / 1000 + 1).toInt()
            nextTick += n * 1000L
            // A short pause is time without pedalling, as coasting: the filter waits and the seconds count.
            if (nowMono - pauseStart > PAUSE_RESET_S * 1000L) beginReset() else coastRun += n
            pauseStart = NONE
        }

        private fun beginReset() {
            filter.beginReset()
            hardHead = 0; hardCount = 0; hardSum = 0.0
        }

        private fun pushHard(w: Double) {
            if (hardCount == HARD_WINDOW) hardSum -= hard[hardHead] else hardCount++
            hard[hardHead] = w
            hardSum += w
            hardHead = (hardHead + 1) % HARD_WINDOW
            if (hardCount == HARD_WINDOW && hardSum / HARD_WINDOW > hardLimit) hardMark = rideTicks
        }

        fun checkpoint() = Checkpoint(
            id, indoor, rideProfileId, line, modelKind, acc.state(), miSum, miCount,
            ftpStats.state(), ftp, startEpochMs, civilNow(), rideTicks,
        )

        fun writeCheckpoint() {
            sinceCheckpoint = 0
            store.writeCheckpoint(checkpoint())
        }
    }
}
