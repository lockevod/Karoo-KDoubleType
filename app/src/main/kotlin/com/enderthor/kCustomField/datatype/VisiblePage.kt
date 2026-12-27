package com.enderthor.kCustomField.datatype

import android.os.SystemClock
import io.hammerhead.karooext.models.DataType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * KDouble fields of the ride page on screen, fed by the extension service. The Karoo keeps the views of every
 * page of the profile started, and each drawing costs the ride app more than us.
 */
internal object VisiblePage {
    /** Type ids; null = page unknown: every field counts as shown. */
    val fields = MutableStateFlow<Set<String>?>(null)

    /** A field repeated on several pages is shown whenever the visible one has it: the copies cannot be told apart. */
    fun shows(typeId: String): Flow<Boolean> = fields.map { it == null || typeId in it }.distinctUntilChanged()

    fun fieldsOf(dataTypeIds: List<String>): Set<String> =
        dataTypeIds.mapNotNull { id -> DataType.fromDataType(id)?.takeIf { it.first == "kcustomfield" }?.second }.toSet()
}

/** Never stopped: if the page the Karoo reports were wrong, the field would be slow, not frozen. */
private const val HIDDEN_DRAW_MS = 10_000L

/** A view's first frame is "--" and its data comes just after: without this, a hidden one would keep "--". */
private const val WARM_UP_MS = 3_000L

/**
 * Frames to draw: all of them while [shown] or in the first [warmUpMs], else one every [hiddenMs]; the newest at once
 * when shown again.
 * The upstream is always collected, so streams, stickies and integrations go on while hidden.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T : Any> Flow<T>.whileShown(
    shown: Flow<Boolean>, hiddenMs: Long = HIDDEN_DRAW_MS, warmUpMs: Long = WARM_UP_MS, now: () -> Long = SystemClock::elapsedRealtime,
): Flow<T> {
    var last: T? = null
    var lastAt = 0L
    var firstAt = 0L
    return combine(shown) { frame, s -> frame to s }.transformLatest { (frame, s) ->
        if (frame === last) return@transformLatest // only the page changed
        if (last == null) firstAt = now()
        if (!s && now() - firstAt >= warmUpMs) delay(lastAt + hiddenMs - now())
        last = frame
        lastAt = now()
        emit(frame)
    }
}
