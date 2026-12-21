package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.AGE_DAYS
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.B_MAX
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.B_MIN
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.DECAY
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_EFFECTIVE_MIN
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_RIDES
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.N_CAP
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.PRIOR_K
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.PRIOR_Y
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.PRIOR_Z
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.THR_FRAC
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.VAR_MIN
import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

@Serializable
data class RideSummary(
    val n: Double, val xMean: Double, val yMean: Double,
    val sxx: Double, val sxy: Double, val syy: Double,
    val ftp: Int, val endEpochMs: Long, val sessionId: String,
    val mi: Double? = null, val miCount: Int = 0,
) {
    fun varOk(): Boolean = n > 0 && sqrt(sxx / n) >= VAR_MIN * ftp

    fun capped(): RideSummary {
        if (n <= N_CAP) return this
        val k = N_CAP / n
        return copy(n = n * k, sxx = sxx * k, sxy = sxy * k, syy = syy * k)
    }
}

@Serializable
data class AccState(
    val n: Int, val xMean: Double, val yMean: Double,
    val sxx: Double, val sxy: Double, val syy: Double,
)

/** Welford running means and co-moments. */
class SummaryAccumulator() {
    var n = 0; private set
    private var xMean = 0.0; private var yMean = 0.0
    private var sxx = 0.0; private var sxy = 0.0; private var syy = 0.0

    constructor(state: AccState) : this() {
        n = state.n; xMean = state.xMean; yMean = state.yMean
        sxx = state.sxx; sxy = state.sxy; syy = state.syy
    }

    fun add(x: Double, y: Double) {
        n++
        val dx = x - xMean; xMean += dx / n
        val dy = y - yMean; yMean += dy / n
        sxx += dx * (x - xMean); syy += dy * (y - yMean); sxy += dx * (y - yMean)
    }

    fun state() = AccState(n, xMean, yMean, sxx, sxy, syy)

    fun toSummary(ftp: Int, endEpochMs: Long, sessionId: String, mi: Double?, miCount: Int) =
        RideSummary(n.toDouble(), xMean, yMean, sxx, sxy, syy, ftp, endEpochMs, sessionId, mi, miCount)
}

@Serializable
data class Line(val a: Double, val b: Double) {
    fun hrAt(p: Double) = a + b * p
}

fun profileValid(ftp: Int, maxHr: Int): Boolean = ftp in 50..600 && maxHr in 100..230

fun hrThreshold(zoneMax: List<Int>, maxHr: Int): Double {
    val ok = zoneMax.size == 5 && zoneMax.zipWithNext().all { (p, q) -> q > p }
    return if (ok) zoneMax[3].toDouble().coerceIn(0.80 * maxHr, 0.95 * maxHr) else THR_FRAC * maxHr
}

fun prior(ftp: Int, hrThreshold: Double, maxHr: Int): Line {
    val y = PRIOR_Y * ftp
    val z = PRIOR_Z * hrThreshold
    val b = (maxHr - z) / (PRIOR_K * (ftp - y))
    return Line(z - b * y, b)
}

sealed interface ModelResult {
    val line: Line
    data class Calibrating(override val line: Line, val rides: Int) : ModelResult
    data class Personal(override val line: Line, val slopeFromPrior: Boolean) : ModelResult
    data class Rejected(override val line: Line, val reason: String) : ModelResult
}

/** [history] newest first, at most 10 rides. */
fun buildModel(
    history: List<RideSummary>, ftp: Int, maxHr: Int, restingHr: Int, prior: Line, nowEpochMs: Long,
): ModelResult {
    val days = history.map { maxOf(0.0, (nowEpochMs - it.endEpochMs) / 86_400_000.0) }
    val age = days.map { exp(-it / AGE_DAYS) }
    val w = history.indices.map { DECAY.pow(it) * age[it] }

    val ok = history.indices.filter { history[it].varOk() }
    var slopeFromPrior = true
    var b = prior.b
    if (ok.size >= 2) {
        val cand = ok.sumOf { w[it] * history[it].sxy } / ok.sumOf { w[it] * history[it].sxx }
        if (cand * ftp in B_MIN..B_MAX) { b = cand; slopeFromPrior = false }
    }

    val effMin = history.indices.sumOf { age[it] * history[it].n } / 60.0
    if (history.size < MIN_RIDES || effMin < MIN_EFFECTIVE_MIN) return ModelResult.Calibrating(prior, history.size)

    val wn = history.indices.sumOf { w[it] * history[it].n }
    val a = history.indices.sumOf { w[it] * history[it].n * (history[it].yMean - b * history[it].xMean) } / wn
    val line = Line(a, b)

    val rest = if (restingHr > 0) restingHr else 40
    val low = line.hrAt(0.5 * ftp); val high = line.hrAt(ftp.toDouble())
    val reason = when {
        low < rest + 5 -> "low"
        high <= low -> "slope"
        high > maxHr + 5 -> "high"
        else -> null
    }
    return if (reason != null) ModelResult.Rejected(prior, reason) else ModelResult.Personal(line, slopeFromPrior)
}
