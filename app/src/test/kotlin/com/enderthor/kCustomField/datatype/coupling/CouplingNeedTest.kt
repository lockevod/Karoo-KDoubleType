package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.CarouselSettings
import com.enderthor.kCustomField.datatype.ClimbFieldSettings
import com.enderthor.kCustomField.datatype.ClimbProfileSettings
import com.enderthor.kCustomField.datatype.ComboFieldSettings
import com.enderthor.kCustomField.datatype.DoubleFieldSettings
import com.enderthor.kCustomField.datatype.DoubleFieldType
import com.enderthor.kCustomField.datatype.HrFieldSettings
import com.enderthor.kCustomField.datatype.KarooAction
import com.enderthor.kCustomField.datatype.OneFieldSettings
import com.enderthor.kCustomField.datatype.OneFieldType
import com.enderthor.kCustomField.datatype.PowerFieldSettings
import com.enderthor.kCustomField.datatype.PowerHrSettings
import com.enderthor.kCustomField.datatype.RollingTime
import com.enderthor.kCustomField.datatype.SextupleFieldSettings
import com.enderthor.kCustomField.datatype.TripleFieldSettings
import io.hammerhead.karooext.models.DataType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingNeedTest {
    private val c = DoubleFieldType(KarooAction.COUPLING)
    private val noPowerHr = PowerHrSettings(
        PowerFieldSettings(secondaries = listOf("POWER30s", "POWER_NORMALIZED", "IF")),
        HrFieldSettings(listOf("AVERAGE_HR", "HRPERCENT", "HR_ZONE")),
        ComboFieldSettings(secondaries = listOf("POWER_NORMALIZED", "HRPERCENT", "IF")),
    )
    /** Every field configured without Coupling. */
    private val none = CouplingFieldSettings(
        double = List(6) { DoubleFieldSettings(it) },
        sextuple = List(3) { SextupleFieldSettings(it) },
        triple = List(3) { TripleFieldSettings(it) },
        rolling = List(3) { OneFieldSettings(it) },
        climb = listOf(ClimbFieldSettings(0)),
        climbProfile = List(2) { ClimbProfileSettings(it) },
        powerHr = noPowerHr,
        carousel = List(2) { CarouselSettings(it) },
    )

    private fun id(typeId: String) = DataType.dataTypeId("kcustomfield", typeId)
    private fun needed(s: CouplingFieldSettings, vararg typeIds: String) = couplingNeeded(typeIds.map(::id), s)

    @Test fun nothingShowsCoupling() {
        val all = listOf(
            "custom-one", "custom-two", "custom-three", "vertical-one", "vertical-two", "vertical-three",
            "sextuple-one", "sextuple-two", "sextuple-three", "triple-one", "triple-two", "triple-three",
            "rolling-one", "rolling-two", "rolling-three", "climb-one", "climbprofile-one",
            "power-one", "hr-one", "powerhr-one", "speed-one", "speeddistance-one", "gears-one", "carousel-one", "carousel-two", "custom-bell",
        )
        assertFalse(needed(none, *all.toTypedArray()))
        assertFalse(couplingNeeded(listOf(DataType.Type.HEART_RATE, DataType.Type.POWER), none))
    }

    @Test fun doubleAndVerticalByListPosition() {
        val d = none.double.toMutableList().apply { this[4] = this[4].copy(secondfield = c) }
        val s = none.copy(double = d)
        assertTrue(needed(s, "vertical-two"))
        assertFalse(needed(s, "custom-two", "vertical-one", "vertical-three"))
    }

    @Test fun sextupleTripleAndClimbAnyPosition() {
        val sx = none.copy(sextuple = none.sextuple.toMutableList().apply { this[2] = this[2].copy(sixthfield = c) })
        assertTrue(needed(sx, "sextuple-three"))
        assertFalse(needed(sx, "sextuple-one"))
        val tr = none.copy(triple = none.triple.toMutableList().apply { this[0] = this[0].copy(thirdfield = c) })
        assertTrue(needed(tr, "triple-one"))
        assertFalse(needed(tr, "triple-two"))
        val cl = none.copy(climb = listOf(ClimbFieldSettings(0, climbOnfield = c)))
        assertTrue(needed(cl, "climb-one"))
    }

    @Test fun rollingOnlyWhenTheMetricCanBeReached() {
        val cf = OneFieldType(KarooAction.COUPLING, isactive = true)
        fun rolling(r: OneFieldSettings) = none.copy(rolling = listOf(r, OneFieldSettings(1), OneFieldSettings(2)))
        assertTrue(needed(rolling(OneFieldSettings(0, onefield = cf.copy(isactive = false))), "rolling-one"))
        val t = RollingTime("LOW", "5s", 5000L)
        assertTrue(needed(rolling(OneFieldSettings(0, secondfield = cf, rollingtime = t)), "rolling-one"))
        assertFalse(needed(rolling(OneFieldSettings(0, secondfield = cf.copy(isactive = false), rollingtime = t)), "rolling-one"))
        assertFalse(needed(rolling(OneFieldSettings(0, thirdfield = cf)), "rolling-one")) // no rotation time
        assertFalse(needed(rolling(OneFieldSettings(0, onefield = cf)), "rolling-two"))
    }

    @Test fun climbProfileStrip() {
        val s = none.copy(climbProfile = listOf(ClimbProfileSettings(0, strip = listOf("HR", "COUPLING", "CADENCE")), ClimbProfileSettings(1)))
        assertTrue(needed(s, "climbprofile-one"))
        assertFalse(needed(none, "climbprofile-one"))
    }

    @Test fun powerAndHrSecondaries() {
        val p = none.copy(powerHr = noPowerHr.copy(power = noPowerHr.power.copy(secondaries = listOf("POWER30s", "COUPLING", "IF"))))
        assertTrue(needed(p, "power-one"))
        assertFalse(needed(p, "hr-one"))
        assertTrue(needed(none.copy(powerHr = PowerHrSettings()), "hr-one")) // defaults include Coupling
        assertTrue(needed(none.copy(powerHr = PowerHrSettings()), "powerhr-one"))
    }

    @Test fun carouselThroughItsViews() {
        val p = none.copy(powerHr = PowerHrSettings())
        val s = p.copy(carousel = listOf(CarouselSettings(0, listOf("custom-one", "power-one")), CarouselSettings(1, listOf("custom-one"))))
        assertTrue(needed(s, "carousel-one"))
        assertFalse(needed(s, "carousel-two"))
        // Only the first 4 allowed views are shown.
        val five = s.copy(carousel = listOf(CarouselSettings(0, listOf("custom-one", "custom-two", "custom-three", "vertical-one", "power-one"))))
        assertFalse(needed(five, "carousel-one"))
    }

    // The Karoo may hand either id format: TYPE_EXT::ext::type or ext::type.
    @Test fun bothIdFormats() {
        val tr = none.copy(triple = none.triple.toMutableList().apply { this[0] = this[0].copy(thirdfield = c) })
        assertTrue(couplingNeeded(listOf("TYPE_EXT::kcustomfield::triple-one"), tr))
        assertTrue(couplingNeeded(listOf("kcustomfield::triple-one"), tr))
        assertFalse(couplingNeeded(listOf("otherext::triple-one"), tr))
    }

    @Test fun wPrimeIsNeededWhileAnyFieldOrCarouselViewShowsIt() {
        fun wNeeded(s: CouplingFieldSettings, typeId: String) = metricNeeded(listOf(id(typeId)), s, KarooAction.WPRIME_BALANCE)
        val on = none.copy(powerHr = noPowerHr.copy(power = noPowerHr.power.copy(showWPrime = true)),
            carousel = listOf(CarouselSettings(0, listOf("hr-one", "power-one")), CarouselSettings(1, listOf("hr-one"))))
        assertTrue(wNeeded(on, "power-one"))
        assertTrue(wNeeded(on, "carousel-one"))
        assertFalse(wNeeded(on, "carousel-two"))
        assertFalse(wNeeded(on.copy(powerHr = noPowerHr.copy(power = noPowerHr.power.copy(showWPrime = false))), "carousel-one"))
        assertFalse(needed(on, "carousel-one"))
    }
}
