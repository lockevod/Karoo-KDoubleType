package com.enderthor.kCustomField.datatype.coupling

import com.enderthor.kCustomField.datatype.coupling.CouplingConfig.REPEAT_N

enum class PowerClass { DATA, ABSENT, SUSPECT }

/** Freshness and repeated-power rule (spec v11 §3.1). Repeats only matter outdoors. */
class PowerClassifier(var outdoor: Boolean) {
    private var ultimoValor = Int.MIN_VALUE
    private var repeticiones = 0

    fun reset() { ultimoValor = Int.MIN_VALUE; repeticiones = 0 }

    fun classify(fresh: Boolean, watts: Double?): PowerClass {
        if (!fresh || watts == null) { repeticiones = 0; return PowerClass.ABSENT }
        val rounded = Math.floor(watts + 0.5).toInt()
        if (rounded > 0 && rounded == ultimoValor) repeticiones++
        else { ultimoValor = rounded; repeticiones = 1 }
        return if (outdoor && repeticiones >= REPEAT_N) PowerClass.SUSPECT else PowerClass.DATA
    }
}
