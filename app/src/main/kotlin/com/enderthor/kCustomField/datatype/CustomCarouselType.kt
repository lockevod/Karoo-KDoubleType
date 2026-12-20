package com.enderthor.kCustomField.datatype

import android.content.Context
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.glance.GlanceModifier
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.streamCarouselSettings
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import io.hammerhead.karooext.models.ViewEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/** Frame shown when the carousel has no usable views. */
private object EmptyFrame

/**
 * One startView's child: starts/stops the current child field and gates its frames by generation,
 * so a cancelled child (preview children keep running for a grace period) never paints over the new one.
 */
private class ChildSlot(private val frames: MutableStateFlow<Any?>, private val diagKey: String?) {
    private val lock = Any()
    private var gen = 0
    private var closed = false
    private var cancel: (() -> Unit)? = null

    fun start(child: SinkView, context: Context, config: ViewConfig) {
        stop()
        val proxy = synchronized(lock) { if (closed) return; Proxy(++gen) }
        try {
            child.startInto(context, config, proxy)
        } catch (e: Exception) {
            Timber.e(e, "CAROUSEL child start failed")
        }
    }

    fun showEmpty() {
        stop()
        synchronized(lock) { if (!closed) frames.value = EmptyFrame }
    }

    fun close() {
        synchronized(lock) { closed = true }
        stop()
    }

    private fun stop() {
        val c = synchronized(lock) { gen++; cancel.also { cancel = null } }
        try { c?.invoke() } catch (e: Exception) { Timber.e(e, "CAROUSEL child cancel failed") }
    }

    private inner class Proxy(private val g: Int) : ViewSink {
        override fun onNext(event: ViewEvent) = Unit // the carousel owns header/stream state

        override fun updateView(view: RemoteViews) {
            val current = synchronized(lock) { (g == gen && !closed).also { if (it) frames.value = view } }
            if (current) Diag.input(diagKey)
        }

        override fun setCancellable(cancellable: () -> Unit) {
            val stale = synchronized(lock) { (g != gen || closed).also { if (!it) cancel = cancellable } }
            // Bases install their cancellable last: a switch/close during startInto must still stop it.
            if (stale) try { cancellable() } catch (e: Exception) { Timber.e(e, "CAROUSEL child cancel failed") }
        }
    }
}

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class CustomCarouselType(
    private val carouselIndex: Int,
    datatype: String,
    private val resolveChild: (String) -> SinkView?,
) : DataTypeImpl("kcustomfield", datatype) {

    private val glance = GlanceRemoteViews()

    private fun viewsOf(settings: List<CarouselSettings>): List<String> =
        filterCarouselViews(settings.getOrNull(carouselIndex)?.views.orEmpty()).filter { resolveChild(it) != null }

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val sink = EmitterSink(emitter)
        Timber.d("CAROUSEL startView $dataTypeId preview=${config.preview}")
        // Per invocation: the SDK may cancel the previous view after this one started.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("CAROUSEL", carouselIndex, config.preview)
        val pacer = ViewPacer()
        val frames = MutableStateFlow<Any?>(null)
        val slot = ChildSlot(frames, diagKey)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        // Whatever ends the scope (cancel, preview grace) also stops the child.
        scope.coroutineContext[Job]?.invokeOnCompletion { slot.close() }

        sink.setCancellable {
            try {
                if (config.preview) {
                    // Same rule as the bases: cancelling a preview at once blanks the profile editor.
                    scope.launch {
                        delay(Delay.PREVIEW_GRACE.time)
                        scope.cancel()
                    }
                    return@setCancellable
                }
                Timber.d("CAROUSEL setCancellable $dataTypeId")
                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                slot.close()
                scope.cancel()
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Timber.e(e, "CAROUSEL cancel error")
            }
        }

        Diag.fieldStart(diagKey, "grid=${config.gridSize} text=${config.textSize}")
        try {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
        } catch (e: Exception) {
            Timber.e(e, "CAROUSEL graphic config failed")
        }

        val prevLabel = context.getString(R.string.carousel_previous)
        val nextLabel = context.getString(R.string.carousel_next)
        val views = context.streamCarouselSettings()
            .map { viewsOf(it) }
            .distinctUntilChanged()
            .onEach { CarouselState.setCount(carouselIndex, it.size) }

        // Child switching: one child at a time, restarted only when the shown view id changes.
        scope.launch {
            combine(views, CarouselState.index(carouselIndex)) { list, index ->
                list.getOrNull(carouselClamp(index, list.size)) ?: ""
            }
                .distinctUntilChanged()
                .retryWhen { cause, attempt -> retryOrStop(cause, attempt) }
                .catch { e -> Timber.e(e, "CAROUSEL views flow error") }
                .collectLatest { id ->
                    val child = resolveChild(id)
                    Timber.d("CAROUSEL $dataTypeId -> '$id'")
                    if (child == null) slot.showEmpty() else slot.start(child, context, config)
                }
        }

        // Auto-advance; never from the preview, which shares the live index.
        if (!config.preview) scope.launch {
            combine(
                context.streamCarouselSettings().map {
                    carouselAutoMs(it.getOrNull(carouselIndex)?.autoTime?.time ?: 0L) to viewsOf(it).size
                }.distinctUntilChanged(),
                CarouselState.index(carouselIndex),
            ) { auto, index -> auto to index }
                .retryWhen { cause, attempt -> retryOrStop(cause, attempt) }
                .catch { e -> Timber.e(e, "CAROUSEL auto flow error") }
                .collectLatest { (auto, observed) ->
                    val (time, size) = auto
                    if (time > 0 && size > 1) {
                        delay(time)
                        // Two live views of this carousel both wake here; only the first may advance.
                        CarouselState.stepIf(carouselIndex, observed, +1)
                    }
                }
        }

        // Render: latest frame only (StateFlow conflates), paced to the SDK's 1 Hz limit.
        scope.launch {
            var lastRendered: Any? = null
            frames.filterNotNull().collect {
                try {
                    pacer.awaitSlot()
                    val frame = frames.value
                    if (frame == null || frame === lastRendered || isCancelled.get()) return@collect
                    Diag.renderStart(diagKey)
                    val view = compose(context, frame, config.preview, prevLabel, nextLabel)
                    if (isCancelled.get()) return@collect
                    sink.updateView(view)
                    pacer.mark()
                    lastRendered = frame
                    Diag.rendered(diagKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // No Diag error call exists (bases only Timber.e, which FileLogTree captures).
                    Timber.e(e, "CAROUSEL render error $dataTypeId") // keep the last frame
                }
            }
        }
    }

    private suspend fun retryOrStop(cause: Throwable, attempt: Long): Boolean {
        if (cause is CancellationException) return false
        delay(Delay.RETRY_SHORT.time)
        return attempt < 4
    }

    private suspend fun compose(context: Context, frame: Any, preview: Boolean, prevLabel: String, nextLabel: String): RemoteViews =
        withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) {
                if (frame is RemoteViews) {
                    Box(modifier = GlanceModifier.fillMaxSize()) {
                        AndroidRemoteViews(frame, GlanceModifier.fillMaxSize())
                        if (!preview) Row(modifier = GlanceModifier.fillMaxSize()) {
                            Box(GlanceModifier.defaultWeight().fillMaxHeight().semantics { contentDescription = prevLabel }.clickable(
                                actionRunCallback<CarouselTapAction>(actionParametersOf(
                                    CarouselTapAction.CarouselKey to carouselIndex, CarouselTapAction.DirKey to -1))
                            )) {}
                            Box(GlanceModifier.defaultWeight().fillMaxHeight().semantics { contentDescription = nextLabel }.clickable(
                                actionRunCallback<CarouselTapAction>(actionParametersOf(
                                    CarouselTapAction.CarouselKey to carouselIndex, CarouselTapAction.DirKey to 1))
                            )) {}
                        }
                    }
                } else {
                    NotSupported(context.getString(R.string.carousel_empty), 21)
                }
            }.remoteViews
        }
}
