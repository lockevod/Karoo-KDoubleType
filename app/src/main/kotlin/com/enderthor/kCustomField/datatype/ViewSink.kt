package com.enderthor.kCustomField.datatype

import android.content.Context
import android.os.Parcel
import android.os.SystemClock
import android.widget.RemoteViews
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.ViewConfig
import io.hammerhead.karooext.models.ViewEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/** karoo-ext's ViewEmitter is final; this seam lets a field's view be started into something else. */
interface ViewSink {
    /**
     * False inside a carousel, which already keeps a frame on screen and paces the Karoo updates
     * itself: the field must not send its own "Searching" frame nor hold back its first real one.
     */
    val standalone: Boolean get() = true
    /** False while the ride page on screen does not have this field. */
    val shown: Flow<Boolean> get() = flowOf(true)
    fun onNext(event: ViewEvent)
    fun updateView(view: RemoteViews)
    /** [updateView], which a sink may skip when the Karoo already shows this very view (see [SentFrame]). */
    fun updateChanged(view: RemoteViews) = updateView(view)
    fun setCancellable(cancellable: () -> Unit)
}

class EmitterSink(private val emitter: ViewEmitter, config: ViewConfig, typeId: String) : ViewSink {
    override val shown = if (config.preview) flowOf(true) else VisiblePage.shows(typeId)
    override fun onNext(event: ViewEvent) = emitter.onNext(event)
    private val sent = SentFrame()
    @Volatile private var accepted = 0L

    private fun emit(view: RemoteViews) {
        // karoo-ext's own rule (wall clock): it drops this update without telling, so the Karoo does not show it.
        val now = System.currentTimeMillis()
        if (now - accepted < 900) sent.forget() else accepted = now
        try { emitter.updateView(view) } catch (e: Throwable) { sent.forget(); throw e }
    }

    // Any frame sent without comparing (the "--" of a start) is now what the Karoo shows.
    override fun updateView(view: RemoteViews) { sent.forget(); emit(view) }
    override fun updateChanged(view: RemoteViews) { if (sent.isNew(view.bytes())) emit(view) }
    override fun setCancellable(cancellable: () -> Unit) = emitter.setCancellable(cancellable)
}

/**
 * The Karoo builds the whole view again on every update (about 24 ms of its ride app for a double field), also
 * when it is the one it already shows: a frame equal, byte for byte, to the last one sent is not sent again.
 * Still sent when [KEEP_MS] old (if frames keep coming: equal data never reached this point): the colours of day and night are chosen by the Karoo when it builds the view, and
 * karoo-ext drops, without telling, an update that comes too soon after another.
 */
internal class SentFrame(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var last: ByteArray? = null
    private var at = 0L

    /** [bytes] null = a frame that cannot be compared: always new. */
    @Synchronized
    fun isNew(bytes: ByteArray?): Boolean {
        val time = now()
        if (bytes != null && bytes.contentEquals(last) && time - at < KEEP_MS) return false
        last = bytes
        at = time
        return true
    }

    @Synchronized
    fun forget() { last = null }

    companion object { const val KEEP_MS = 10_000L }
}

/** The view as it travels to the Karoo; null with a bitmap in it (the wind arrow), which is not written in line. */
private fun RemoteViews.bytes(): ByteArray? {
    val parcel = Parcel.obtain()
    return try {
        writeToParcel(parcel, 0)
        parcel.marshall()
    } catch (e: RuntimeException) {
        null
    } finally {
        parcel.recycle()
    }
}

/**
 * Where every field runs its streams, all on one lane at a time (composition is on Main and cancels come from binder
 * threads: locks are still needed). A sensor value crosses about ten operators; on plain
 * Dispatchers.IO each step could wake another thread (~19 wake-ups per value measured on a Karoo 3; one lane halves the CPU).
 * Never block in it: all fields would wait. ViewSink.onNext and updateView are synchronous calls to the Karoo: see [send].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal val fieldDispatcher = Dispatchers.IO.limitedParallelism(1)

/** updateView without holding [fieldDispatcher] while the Karoo answers. */
internal suspend fun ViewSink.send(view: RemoteViews) = withContext(Dispatchers.IO) { updateView(view) }

interface SinkView {
    fun startInto(context: Context, config: ViewConfig, sink: ViewSink)
}

/**
 * The view's pacer. Inside a carousel the first 1.5 s are free: the seed frame ("--") must not make the first
 * one with data wait 950 ms, which made it just miss the carousel's own slot and show up a second late.
 */
internal fun ViewSink.newPacer() = ViewPacer(freeMs = if (standalone) 0L else 1_500L)
