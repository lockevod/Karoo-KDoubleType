package com.enderthor.kCustomField.datatype.coupling

/** Spec v11 §5.1. Single versioned source of every factory constant. */
object CouplingConfig {
    const val VERSION = 1
    const val TAU_UP = 60.0
    const val TAU_DOWN = 120.0
    const val DEAD_S = 3
    const val WARMUP_S = 180
    const val FLOOR_SHOW = 0.40
    const val FLOOR_LEARN = 0.30
    const val RESUME_BLOCK_S = 90
    const val RESET_AVG_S = 30
    const val PAUSE_RESET_S = 120
    const val HARD_PCT = 1.20
    const val HARD_BLOCK_S = 20
    const val HARD_WINDOW = 10
    const val SMOOTH_S = 120
    const val MIN_WINDOW_SAMPLES = 30
    const val HOLD_S = 5
    const val RETAIN_S = 180
    const val STALE_S = 3
    const val GAP_RESET_S = 30
    /** No samples for this long after coasting more than GAP_RESET_S: measured on a real ride, the reading is back within its noise by then. */
    const val COAST_BLOCK_S = 60
    const val REPEAT_N = 10
    const val CHECKPOINT_S = 60
    const val MAX_CATCHUP_TICKS = 30
    const val DECAY = 0.8
    const val AGE_DAYS = 90.0
    const val N_CAP = 3600.0
    const val MIN_RIDES = 2
    const val MIN_EFFECTIVE_MIN = 30.0
    const val MIN_SAVE_N = 300
    const val MIN_MI_N = 300
    const val HISTORY = 10
    const val VAR_MIN = 0.10
    const val B_MIN = 35.0
    const val B_MAX = 140.0
    const val THR_FRAC = 0.92
    const val S_INITIAL = 0.05
    const val S_MIN = 0.03
    const val MIN_MI_FOR_SD = 5
    const val PRIOR_Y = 0.25
    const val PRIOR_Z = 0.55
    const val PRIOR_K = 1.35
}
