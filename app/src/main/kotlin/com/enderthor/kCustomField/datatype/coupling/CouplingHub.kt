package com.enderthor.kCustomField.datatype.coupling

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Latest engine snapshot, published by [CouplingRunner] and read by the views. */
object CouplingHub {
    private val state = MutableStateFlow(CouplingSnapshot.EMPTY)
    val snapshot: StateFlow<CouplingSnapshot> = state.asStateFlow()

    internal fun publish(s: CouplingSnapshot) {
        state.value = s
    }
}
