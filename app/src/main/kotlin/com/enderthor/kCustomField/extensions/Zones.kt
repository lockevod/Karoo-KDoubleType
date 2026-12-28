package com.enderthor.kCustomField.extensions

import io.hammerhead.karooext.models.UserProfile
import com.enderthor.kCustomField.R
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.roundToInt


@Serializable
data class zoneslope(val min: Double, val max: Double)

enum class Zone(val colorResource: Int, val colorZwift: Int) {
    Zone0(R.color.zone0, R.color.zone1switft),
    Zone1(R.color.zone9, R.color.zone1switft),
    Zone2(R.color.zone2, R.color.zone2switft),
    Zone3(R.color.zone3, R.color.zone3switft),
    Zone4(R.color.zone4, R.color.zone4switft),
    Zone5(R.color.zone5, R.color.zone5switft),
    Zone6(R.color.zone6, R.color.zone6switft),
    Zone7(R.color.zone7, R.color.zone7switft),
    Zone8(R.color.zone8, R.color.zone7switft)
    //Zone9(R.color.zone1)
}


val slopeZones = listOf(
    zoneslope(min = 0.0, max = 1.9),
    zoneslope(min = 1.901, max = 4.9),
    zoneslope(min = 4.901, max = 7.9),
    zoneslope(min = 7.901, max = 10.9),
    zoneslope(min = 10.901, max = 13.9),
    zoneslope(min = 13.901, max = 19.9),
    zoneslope(min = 19.901, max = 99.5)
)

// Zonas para W' Balance Prime (porcentaje de batería anaeróbica)
val wprimeZones = listOf(
    zoneslope(min = 0.0, max = 29.9),    // 0-30%: Zona Roja (Crítica)
    zoneslope(min = 30.0, max = 54.9),   // 30-55%: Zona Naranja (Media-Baja)
    zoneslope(min = 55.0, max = 79.9),   // 55-80%: Zona Amarilla (Media-Alta)
    zoneslope(min = 80.0, max = 100.0)   // 80-100%: Zona Verde (Alta)
)

val zones = mapOf(
    1 to listOf(Zone.Zone7),
    2 to listOf(Zone.Zone1, Zone.Zone7),
    3 to listOf(Zone.Zone1, Zone.Zone3, Zone.Zone7),
    4 to listOf(Zone.Zone1, Zone.Zone3, Zone.Zone5, Zone.Zone7),
    5 to listOf(Zone.Zone1, Zone.Zone2, Zone.Zone3, Zone.Zone5, Zone.Zone7),
    6 to listOf(Zone.Zone1, Zone.Zone2, Zone.Zone3, Zone.Zone5, Zone.Zone7, Zone.Zone8),
    7 to listOf(Zone.Zone1, Zone.Zone2, Zone.Zone3, Zone.Zone5, Zone.Zone6, Zone.Zone7, Zone.Zone8),
    8 to listOf(Zone.Zone1, Zone.Zone1, Zone.Zone2, Zone.Zone3, Zone.Zone5, Zone.Zone6, Zone.Zone7, Zone.Zone8),
    9 to listOf(Zone.Zone1, Zone.Zone1, Zone.Zone2, Zone.Zone3, Zone.Zone4, Zone.Zone5, Zone.Zone6, Zone.Zone7, Zone.Zone8)
)
/*
inline fun <reified T> getZone(userZones: List<T>, value: Double): Zone? {
    val zoneList = zones[userZones.size] ?: return null
    val valueabs = floor(value.absoluteValue)

    for (i in userZones.indices) {
        val zone = userZones[i]
        val min = when (zone) {
            is UserProfile.Zone -> zone.min.toDouble()
            is zoneslope -> zone.min
            else -> return null
        }
        val max = when (zone) {
            is UserProfile.Zone -> zone.max.toDouble()
            is zoneslope -> zone.max
            else -> return null
        }

        if (valueabs >= min && valueabs < max) {
            return zoneList.getOrNull(i) ?: Zone.Zone7
        }
    }


    val lastZone = userZones.lastOrNull() ?: return null
    val lastMax = when (lastZone) {
        is UserProfile.Zone -> lastZone.max.toDouble()
        is zoneslope -> 99.0
        else -> return null
    }

    if (valueabs >= lastMax) {
        return zoneList.lastOrNull()
    }

    return null
}
*/
// Improvement from jpweytjens. Modified by Enderthor
inline fun <reified T> getZone(userZones: List<T>, value: Double): Zone? {
    val zoneList = zones[userZones.size] ?: return null
    val valueabs = value.absoluteValue

    // Verificar si el valor está en alguna zona definida
    for (i in userZones.indices) {
        val zone = userZones[i]
        val min = when (zone) {
            is UserProfile.Zone -> zone.min.toDouble()
            is zoneslope -> zone.min
            else -> return null
        }
        val max = when (zone) {
            is UserProfile.Zone -> zone.max.toDouble()
            is zoneslope -> zone.max
            else -> return null
        }

        // Condición de límite simplificada
        if (valueabs >= min && valueabs <= max) {
            return zoneList.getOrNull(i) ?: Zone.Zone1
        }
    }

    // Manejar valores más allá de las zonas definidas
    val lastZone = userZones.lastOrNull() ?: return null
    val lastMax = when (lastZone) {
        is UserProfile.Zone -> lastZone.max.toDouble()
        is zoneslope -> 99.0
        else -> return null
    }

    if (valueabs >= lastMax) {
        return zoneList.lastOrNull() ?: Zone.Zone8
    }

    // Si no hay coincidencia exacta, encontrar la zona más cercana
    var closestZone: Zone? = null
    var minDistance = Double.MAX_VALUE

    for (i in userZones.indices) {
        val zone = userZones[i]
        val min = when (zone) {
            is UserProfile.Zone -> zone.min.toDouble()
            is zoneslope -> zone.min
            else -> return null
        }
        val max = when (zone) {
            is UserProfile.Zone -> zone.max.toDouble()
            is zoneslope -> zone.max
            else -> return null
        }

        // Calcular distancia al centro de la zona
        val zoneCenter = (min + max) / 2
        val distance = abs(valueabs - zoneCenter)

        if (distance < minDistance) {
            minDistance = distance
            closestZone = zoneList.getOrNull(i) ?: Zone.Zone1
        }
    }

    return closestZone ?: Zone.Zone3
}

/**
 * Official KDouble/Karoo zone colour for the graphical fields, with the four pastel ones (pale cyan, mint,
 * light orange, salmon) more saturated so they stand out; same hues, so the zones keep their meaning.
 */
fun graphicZoneColor(context: android.content.Context, zone: Zone): Int = when (zone.colorResource) {
    com.enderthor.kCustomField.R.color.zone9 -> 0xFF3DB8D6.toInt()
    com.enderthor.kCustomField.R.color.zone2 -> 0xFF1FD98A.toInt()
    com.enderthor.kCustomField.R.color.zone4 -> 0xFFFDB515.toInt()
    com.enderthor.kCustomField.R.color.zone5 -> 0xFFF9743F.toInt()
    else -> androidx.core.content.ContextCompat.getColor(context, zone.colorResource)
}

/**
 * Descent blues (ARGB): normal, and steep (from -8 %). Only two, because a tag must stand out from both the white
 * day background and the black night one (>= 3:1 each), which leaves a narrow range of blues; the text on them
 * (onColor) is black on the first and white on the second, which also tells them apart.
 */
val DESCENT_BLUES = intArrayOf(0xFF2386D9.toInt(), 0xFF0A5FB0.toInt())

/** A grade without its sign in tenths, as shown (halves away from zero, as "%.1f"). */
private fun shownSteepness(grade: Double) = if (grade.isNaN()) 0.0 else (grade.absoluteValue * 10).roundToInt() / 10.0

/** Blue of a descent steeper than -3 %; null for the rest: down to -3 % it is as good as flat. */
fun descentBlue(grade: Double): Int? {
    val steepness = shownSteepness(grade)
    return if (grade >= 0 || steepness <= 3.0) null else DESCENT_BLUES[if (steepness >= 8.0) 1 else 0]
}

/**
 * Colour for each band of [slopeZones]. From 5 % as the Karoo Climber, read off a Karoo 3 (2026-12-28: grades and
 * colours of its cells over a ride): yellow to 7.9, salmon to 10.9, orange to 13.9, red to 19.9, purple above; it has
 * no amber (zone 4), and its red/purple limit was not seen: 20 % is ours. Below 5 % ours: green on the flat and pale
 * green to 4.9 (the Climber has them the other way round, on a dark background: its pale green is lost on white).
 */
private val CLIMBER_COLORS = intArrayOf(
    R.color.zone1, R.color.zone2, R.color.zone3, R.color.zone5, R.color.zone6, R.color.zone7, R.color.zone8,
)

/** Colour resource of a climb's grade. */
internal fun climberColorRes(grade: Double): Int {
    val band = slopeZones.indexOfFirst { shownSteepness(grade) <= it.max }
    // Steeper than the last band (a spike in the data): still the steepest colour, not the flat one.
    return CLIMBER_COLORS[if (grade < 0) 0 else if (band < 0) CLIMBER_COLORS.lastIndex else band]
}

/**
 * Colour of a grade in every field: green on the flat (and down to -3 %, as good as flat), the Climber's colours on
 * the climbs, the descent blues below -3 %; the Zwift palette when chosen.
 */
fun slopeColor(context: android.content.Context, grade: Double, zwift: Boolean): Int = descentBlue(grade) ?: run {
    val zone = getZone(slopeZones, if (grade < 0) 0.0 else shownSteepness(grade)) ?: Zone.Zone1
    androidx.core.content.ContextCompat.getColor(context, if (zwift) zone.colorZwift else climberColorRes(grade))
}
