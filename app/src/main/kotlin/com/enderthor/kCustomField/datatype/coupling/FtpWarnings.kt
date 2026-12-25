package com.enderthor.kCustomField.datatype.coupling

import kotlinx.serialization.Serializable

private const val WINDOW = 1200

@Serializable
data class FtpWarningState(val highStreak: Int = 0, val high: Boolean = false, val low: Boolean = false, val ftp: Int = 0)

@Serializable
data class RideFtpStatsState(
    val pedalTicks: Int, val pedalBelow: Int, val best20: Double?,
    val contiguous: Int, val sum: Double, val ring: List<Double>,
)

/** Per-ride FTP evidence. Ring head is derived: contiguous % WINDOW (break resets to 0). */
class RideFtpStats() {
    var pedalTicks = 0; private set
    var pedalBelow = 0; private set
    var best20: Double? = null; private set
    private var contiguous = 0
    private var sum = 0.0
    private val ring = DoubleArray(WINDOW)

    constructor(state: RideFtpStatsState) : this() {
        pedalTicks = state.pedalTicks; pedalBelow = state.pedalBelow; best20 = state.best20
        contiguous = state.contiguous; sum = state.sum
        state.ring.forEachIndexed { i, v -> if (i < WINDOW) ring[i] = v }
    }

    // Slots past `contiguous` are overwritten before they are read: only the first min(contiguous, WINDOW) are saved.
    fun state() = RideFtpStatsState(pedalTicks, pedalBelow, best20, contiguous, sum, ring.copyOf(minOf(contiguous, WINDOW)).toList())

    fun onDataTick(watts: Double, belowFloor: Boolean) {
        if (watts > 0) { pedalTicks++; if (belowFloor) pedalBelow++ }
        val i = contiguous % WINDOW
        if (contiguous >= WINDOW) sum -= ring[i]
        ring[i] = watts; sum += watts; contiguous++
        if (contiguous >= WINDOW) {
            val m = sum / WINDOW
            if (best20 == null || m > best20!!) best20 = m
        }
    }

    fun onBreak() { contiguous = 0; sum = 0.0 }
}

fun FtpWarningState.onFtp(ftp: Int) = FtpWarningState(0, false, false, ftp)

fun FtpWarningState.onRideClosed(rideMinutes: Double, stats: RideFtpStats, ftp: Int): FtpWarningState {
    var s = copy(ftp = ftp)
    if (stats.pedalTicks == 0) return s // no power data (no meter): no evidence either way
    if (rideMinutes > 20) {
        val met = stats.pedalBelow.toDouble() / stats.pedalTicks > 0.70
        s = if (met) s.copy(highStreak = s.highStreak + 1, high = s.highStreak + 1 >= 3)
        else s.copy(highStreak = 0, high = false)
    }
    val b = stats.best20
    if (b != null && 0.95 * b > 1.05 * ftp) s = s.copy(low = true)
    return s
}

/** Applies one closed ride to the stored warnings (an FTP change since they were stored clears them first). */
fun FtpWarningState.withRide(cp: Checkpoint): FtpWarningState =
    (if (ftp != cp.ftp) onFtp(cp.ftp) else this).onRideClosed(cp.rideSeconds / 60.0, RideFtpStats(cp.ftpStats), cp.ftp)
