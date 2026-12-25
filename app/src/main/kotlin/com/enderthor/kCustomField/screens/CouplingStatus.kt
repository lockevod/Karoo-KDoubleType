package com.enderthor.kCustomField.screens

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig
import com.enderthor.kCustomField.datatype.coupling.ModelResult
import com.enderthor.kCustomField.datatype.coupling.RideSummary
import com.enderthor.kCustomField.datatype.coupling.TypeStatus
import com.enderthor.kCustomField.datatype.coupling.EngineProfile
import com.enderthor.kCustomField.datatype.coupling.buildModel
import com.enderthor.kCustomField.datatype.coupling.hrThreshold
import com.enderthor.kCustomField.datatype.coupling.prior
import com.enderthor.kCustomField.datatype.coupling.profileValid

sealed interface CouplingStatus {
    data class Calibrating(val rides: Int) : CouplingStatus
    object Personal : CouplingStatus
    object PersonalPendingProfile : CouplingStatus
    data class Rejected(val reason: String) : CouplingStatus
    /** No user profile available to the config UI and enough rides: only the ride count is known. */
    data class Rides(val rides: Int) : CouplingStatus
}

/** The config activity has no profile stream, so [profile] is normally null (ride count only). */
fun couplingStatus(history: List<RideSummary>, profile: EngineProfile?, nowEpochMs: Long): CouplingStatus {
    if (profile == null) {
        return if (history.size < CouplingConfig.MIN_RIDES) CouplingStatus.Calibrating(history.size) else CouplingStatus.Rides(history.size)
    }
    if (history.size < CouplingConfig.MIN_RIDES) return CouplingStatus.Calibrating(history.size)
    if (!profileValid(profile.ftp, profile.maxHr)) return CouplingStatus.PersonalPendingProfile
    val p = prior(profile.ftp, hrThreshold(profile.hrZoneMax, profile.maxHr), profile.maxHr)
    return when (val m = buildModel(history, profile.ftp, profile.maxHr, profile.restingHr, p, nowEpochMs)) {
        is ModelResult.Calibrating -> CouplingStatus.Calibrating(m.rides)
        is ModelResult.Personal -> CouplingStatus.Personal
        is ModelResult.Rejected -> CouplingStatus.Rejected(m.reason)
    }
}

/** Live engine status (same process as the extension) to the card status; ftp flags come from the same [TypeStatus]. */
fun couplingStatusOf(t: TypeStatus): CouplingStatus = when (t.model) {
    "personal" -> CouplingStatus.Personal
    "personal_prior_slope" -> CouplingStatus.PersonalPendingProfile
    "rejected" -> CouplingStatus.Rejected(t.reason ?: "")
    else -> CouplingStatus.Calibrating(t.rides)
}
