package com.enderthor.kCustomField.screens

import com.enderthor.kCustomField.datatype.coupling.EngineProfile
import com.enderthor.kCustomField.datatype.coupling.RideSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class CouplingStatusTest {
    private val now = 1_000_000_000_000L
    private fun ride(i: Int) = RideSummary(3600.0, 120.0, 130.0, 3600.0 * 900, 3600.0 * 900 * 0.38, 0.0, 232, now - i * 3_600_000L, "s$i")
    private val profile = EngineProfile(232, 185, 50, listOf(110, 130, 150, 174, 185))

    @Test fun noProfileCountsRides() {
        assertEquals(CouplingStatus.Calibrating(0), couplingStatus(emptyList(), null, now))
        assertEquals(CouplingStatus.Calibrating(1), couplingStatus(listOf(ride(0)), null, now))
        assertEquals(CouplingStatus.Rides(2), couplingStatus(listOf(ride(0), ride(1)), null, now))
    }

    @Test fun invalidProfileIsPending() {
        val bad = profile.copy(ftp = 0)
        assertEquals(CouplingStatus.PersonalPendingProfile, couplingStatus(listOf(ride(0), ride(1)), bad, now))
        assertEquals(CouplingStatus.Calibrating(1), couplingStatus(listOf(ride(0)), bad, now))
    }

    @Test fun validProfileUsesModel() {
        val st = couplingStatus(listOf(ride(0), ride(1)), profile, now)
        assert(st is CouplingStatus.Personal || st is CouplingStatus.Rejected) { st.toString() }
    }
}

class CouplingStatusLiveTest {
    private fun t(m: String, reason: String? = null) = com.enderthor.kCustomField.datatype.coupling.TypeStatus(m, 3, reason, false, false)

    @Test fun mapsEveryModel() {
        assertEquals(CouplingStatus.Personal, couplingStatusOf(t("personal")))
        assertEquals(CouplingStatus.PersonalPendingProfile, couplingStatusOf(t("personal_prior_slope")))
        assertEquals(CouplingStatus.Rejected("slope"), couplingStatusOf(t("rejected", "slope")))
        assertEquals(CouplingStatus.Calibrating(3), couplingStatusOf(t("calibrating")))
        assertEquals(CouplingStatus.Calibrating(3), couplingStatusOf(t("calibrating", "profile")))
    }
}
