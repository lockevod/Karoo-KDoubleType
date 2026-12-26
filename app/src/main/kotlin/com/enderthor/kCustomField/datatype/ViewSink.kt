package com.enderthor.kCustomField.datatype

import android.content.Context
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
    fun setCancellable(cancellable: () -> Unit)
}

class EmitterSink(private val emitter: ViewEmitter, config: ViewConfig, typeId: String) : ViewSink {
    override val shown = if (config.preview) flowOf(true) else VisiblePage.shows(typeId)
    override fun onNext(event: ViewEvent) = emitter.onNext(event)
    override fun updateView(view: RemoteViews) = emitter.updateView(view)
    override fun setCancellable(cancellable: () -> Unit) = emitter.setCancellable(cancellable)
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
