package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.Band
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState

/** Coupling % shown in a field; null while there is nothing to show. */
fun couplingStreamValue(s: CouplingSnapshot): Double? =
    if (s.state == DisplayState.NO_VALUE) null else s.percent?.toDouble()

/** ARGB band colour, only for a personal model; null = default field colour. */
fun couplingBandColor(s: CouplingSnapshot): Int? {
    if (s.state != DisplayState.CURRENT_PERSONAL) return null
    return when (s.band) {
        Band.WARN -> 0xFFFFF500.toInt()
        Band.HARD -> 0xFFFE581F.toInt()
        Band.BETTER -> 0xFF60A0FF.toInt()
        Band.NORMAL, null -> null
    }
}

/** Signed integer percent ("+4", "-3", "0"); no unit, like HRPERCENT. */
fun formatCoupling(value: Double): String {
    val v = Math.round(value).toInt()
    return if (v > 0) "+$v" else v.toString()
}
