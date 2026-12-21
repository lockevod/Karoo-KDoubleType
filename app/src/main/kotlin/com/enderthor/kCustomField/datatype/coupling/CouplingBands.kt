package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_MI_FOR_SD
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.SMOOTH_S
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.S_INITIAL
import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.S_MIN
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sqrt

/** Half away from zero, exact (no tolerance). */
fun percentOf(d: Double): Int {
    val v = floor(abs(d * 100) + 0.5).toInt()
    return if (d < 0) -v else v
}

enum class Band { NORMAL, WARN, HARD, BETTER }

fun bandOf(v: Int, s: Int): Band = when {
    v > 2 * s -> Band.HARD
    v > s -> Band.WARN
    v < -s -> Band.BETTER
    else -> Band.NORMAL
}

fun bandWidth(mi: List<Double>): Int {
    val s = if (mi.size < MIN_MI_FOR_SD) S_INITIAL else {
        val mean = mi.average()
        maxOf(S_MIN, sqrt(mi.sumOf { (it - mean) * (it - mean) } / (mi.size - 1)))
    }
    return round(s * 100).toInt()
}

/** Ring of the last SMOOTH_S ticks, each a valid d or empty. No allocation per push. */
class DWindow {
    private val ring = DoubleArray(SMOOTH_S)
    private val valid = BooleanArray(SMOOTH_S)
    private var head = 0
    private var sum = 0.0
    var count = 0; private set
    val mean: Double get() = if (count == 0) 0.0 else sum / count

    fun push(d: Double?) {
        if (valid[head]) { sum -= ring[head]; count-- }
        if (d != null) { ring[head] = d; valid[head] = true; sum += d; count++ } else valid[head] = false
        head = (head + 1) % SMOOTH_S
    }
}
