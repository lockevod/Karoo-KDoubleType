package com.enderthor.kCustomField.datatype

import android.content.Context
import android.widget.RemoteViews
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.ViewConfig
import io.hammerhead.karooext.models.ViewEvent

/** karoo-ext's ViewEmitter is final; this seam lets a field's view be started into something else. */
interface ViewSink {
    fun onNext(event: ViewEvent)
    fun updateView(view: RemoteViews)
    fun setCancellable(cancellable: () -> Unit)
}

class EmitterSink(private val emitter: ViewEmitter) : ViewSink {
    override fun onNext(event: ViewEvent) = emitter.onNext(event)
    override fun updateView(view: RemoteViews) = emitter.updateView(view)
    override fun setCancellable(cancellable: () -> Unit) = emitter.setCancellable(cancellable)
}

interface SinkView {
    fun startInto(context: Context, config: ViewConfig, sink: ViewSink)
}
