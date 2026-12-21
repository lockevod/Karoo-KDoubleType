package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.Band
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType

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

/** Extra DataPoint field carrying [couplingBandCode], so a band change at the same percent re-renders. */
const val COUPLING_BAND_FIELD = "COUPLING_BAND"

/** 0 = no zone colour, 1 = WARN, 2 = HARD, 3 = BETTER. */
fun couplingBandCode(s: CouplingSnapshot): Int = when (couplingBandColor(s)) {
    null -> 0
    else -> when (s.band) { Band.WARN -> 1; Band.HARD -> 2; else -> 3 }
}

fun couplingColorFromCode(code: Int): Int? = when (code) {
    1 -> 0xFFFFF500.toInt()
    2 -> 0xFFFE581F.toInt()
    3 -> 0xFF60A0FF.toInt()
    else -> null
}

/** Whether the slot paints a zone colour (otherwise default text/icon colours are used). */
fun couplingHasZoneColor(code: Int): Boolean = code != 0

fun couplingDataPoint(s: CouplingSnapshot): DataPoint? = couplingStreamValue(s)?.let {
    DataPoint("COUPLING", mapOf(DataType.Field.SINGLE to it, COUPLING_BAND_FIELD to couplingBandCode(s).toDouble()))
}

/** Signed integer percent ("+4", "-3", "0"); no unit, like HRPERCENT. */
fun formatCoupling(value: Double): String {
    val v = value.toInt() // already an integer percent from the engine
    return if (v > 0) "+$v" else v.toString()
}
