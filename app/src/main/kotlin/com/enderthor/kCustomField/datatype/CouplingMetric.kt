package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.datatype.coupling.Band
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType

/**
 * Coupling % a field shows; NaN ("--") without one. The last value stays while there is no current one (RETAINED,
 * up to 3 min, without band colour, marked "~" by estimateMarker), as in the graphic fields: after each surge or descent there is none for minutes.
 */
fun couplingStreamValue(s: CouplingSnapshot): Double = when (s.state) {
    DisplayState.CURRENT_CAL, DisplayState.CURRENT_PERSONAL, DisplayState.RETAINED -> s.percent?.toDouble() ?: Double.NaN
    DisplayState.NO_VALUE -> Double.NaN
}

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

/** Extra DataPoint fields: display state (ordinal) and FTP warning (0/1), so state-only changes re-render. */
const val COUPLING_STATE_FIELD = "COUPLING_STATE"
const val COUPLING_FTP_FIELD = "COUPLING_FTP"

/** Always Streaming-able: "no value" is a NaN SINGLE, not a missing stream (that would hit the sticky / show 0). */
fun couplingDataPoint(s: CouplingSnapshot): DataPoint = DataPoint(
    "COUPLING",
    mapOf(
        DataType.Field.SINGLE to couplingStreamValue(s),
        COUPLING_BAND_FIELD to couplingBandCode(s).toDouble(),
        COUPLING_STATE_FIELD to s.state.ordinal.toDouble(),
        COUPLING_FTP_FIELD to if (s.ftpWarning) 1.0 else 0.0,
    ),
)

/** Integer percent, the sign only when negative ("4", "-3", "0": cells are narrow); no unit, like HRPERCENT. "--" when there is no value (NaN). */
fun formatCoupling(value: Double): String {
    if (!value.isFinite()) return "--"
    return value.toInt().toString() // already an integer percent from the engine
}
