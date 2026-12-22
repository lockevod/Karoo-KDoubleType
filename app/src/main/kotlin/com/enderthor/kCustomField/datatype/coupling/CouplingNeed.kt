package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.CarouselSettings
import com.enderthor.kCustomField.datatype.ClimbFieldSettings
import com.enderthor.kCustomField.datatype.ClimbProfileSettings
import com.enderthor.kCustomField.datatype.DoubleFieldSettings
import com.enderthor.kCustomField.datatype.DoubleFieldType
import com.enderthor.kCustomField.datatype.KarooAction
import com.enderthor.kCustomField.datatype.OneFieldSettings
import com.enderthor.kCustomField.datatype.PowerHrSettings
import com.enderthor.kCustomField.datatype.SextupleFieldSettings
import com.enderthor.kCustomField.datatype.TripleFieldSettings
import com.enderthor.kCustomField.datatype.filterCarouselViews
import com.enderthor.kCustomField.datatype.stripActions
import io.hammerhead.karooext.models.DataType

/** Every KDouble field setting that can put Coupling on screen (as the stream functions return them). */
data class CouplingFieldSettings(
    val double: List<DoubleFieldSettings>,
    val sextuple: List<SextupleFieldSettings>,
    val triple: List<TripleFieldSettings>,
    val rolling: List<OneFieldSettings>,
    val climb: List<ClimbFieldSettings>,
    val climbProfile: List<ClimbProfileSettings>,
    val powerHr: PowerHrSettings,
    val carousel: List<CarouselSettings>,
)

// Each list is indexed by position, as the field bases read them (KarooCustomFieldExtension.types).
private val DOUBLE_IDS = listOf("custom-one", "custom-two", "custom-three", "vertical-one", "vertical-two", "vertical-three")
private val SEXTUPLE_IDS = listOf("sextuple-one", "sextuple-two", "sextuple-three")
private val TRIPLE_IDS = listOf("triple-one", "triple-two", "triple-three")
private val ROLLING_IDS = listOf("rolling-one", "rolling-two", "rolling-three")
private val CLIMB_PROFILE_IDS = listOf("climbprofile-one")
private val CAROUSEL_IDS = listOf("carousel-one", "carousel-two")


/**
 * Whether a KDouble field with [typeId] can show the metric [c] (Coupling, W′ balance). Size-dependent hiding (Power/HR cells, the
 * climb-profile strip) is not known here, so a configured metric counts as shown.
 */
fun fieldShows(typeId: String, s: CouplingFieldSettings, c: KarooAction): Boolean {
    fun Iterable<DoubleFieldType>.anyShows() = any { it.kaction == c }
    DOUBLE_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        return s.double.getOrNull(i)?.let { listOf(it.onefield, it.secondfield).anyShows() } == true
    }
    SEXTUPLE_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        return s.sextuple.getOrNull(i)?.let {
            listOf(it.onefield, it.secondfield, it.thirdfield, it.fourthfield, it.fifthfield, it.sixthfield).anyShows()
        } == true
    }
    TRIPLE_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        return s.triple.getOrNull(i)?.let { listOf(it.onefield, it.secondfield, it.thirdfield).anyShows() } == true
    }
    ROLLING_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        val r = s.rolling.getOrNull(i) ?: return false
        // Same rule as CustomRollingTypeBase: the 2nd/3rd metric is reached only when active and rotating.
        val rotates = r.rollingtime.time > 0L
        return r.onefield.kaction == c ||
            listOf(r.secondfield, r.thirdfield).any { rotates && it.isactive && it.kaction == c }
    }
    CLIMB_PROFILE_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        return s.climbProfile.getOrNull(i)?.stripActions()?.contains(c) == true
    }
    CAROUSEL_IDS.indexOf(typeId).takeIf { it >= 0 }?.let { i ->
        // filterCarouselViews drops carousels, so this cannot recurse.
        return filterCarouselViews(s.carousel.getOrNull(i)?.views.orEmpty()).any { fieldShows(it, s, c) }
    }
    return when (typeId) {
        "climb-one" -> s.climb.getOrNull(0)?.let {
            listOf(it.onefield, it.secondfield, it.thirdfield, it.fourthfield, it.climbfield, it.climbOnfield).anyShows()
        } == true
        "power-one" -> c.name in s.powerHr.power.secondaries || (c == KarooAction.WPRIME_BALANCE && s.powerHr.power.showWPrime)
        "hr-one" -> c.name in s.powerHr.hr.secondaries
        "powerhr-one" -> c.name in s.powerHr.combo.secondaries
        else -> false
    }
}

/** True when any element of the active ride profile ([dataTypeIds]) is a KDouble field that shows [metric]. */
fun metricNeeded(dataTypeIds: List<String>, s: CouplingFieldSettings, metric: KarooAction): Boolean = dataTypeIds.any { id ->
    // fromDataType accepts both TYPE_EXT::ext::type and ext::type.
    DataType.fromDataType(id)?.let { (ext, type) -> ext == "kcustomfield" && fieldShows(type, s, metric) } == true
}

fun couplingNeeded(dataTypeIds: List<String>, s: CouplingFieldSettings): Boolean = metricNeeded(dataTypeIds, s, KarooAction.COUPLING)
