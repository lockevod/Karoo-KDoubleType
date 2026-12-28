package com.enderthor.kCustomField.datatype

import android.content.Context
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.streamCarouselSettings
import com.enderthor.kCustomField.screens.carouselTitleRes
import com.enderthor.kCustomField.screens.carouselViewLabel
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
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

/** Text shown only when a view has drawn nothing after [SEARCHING_MS]. */
internal const val SEARCHING_TEXT = "Searching ..."

/** Start-up frames ("--") held back: on the Karoo the real data arrives 70-190 ms after the switch, and a frame shown stays 1 s. */
private const val HOLD_MS = 300L
private const val SEARCHING_MS = 2_000L

/**
 * One startView's child: starts/stops the current child field and gates its frames by generation,
 * so a cancelled child (preview children keep running for a grace period) never paints over the new one.
 */
internal class ChildSlot(
    private val frames: MutableStateFlow<Any?>,
    private val diagKey: String?,
    private val shown: Flow<Boolean> = flowOf(true),
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = Any()
    private var gen = 0
    private var closed = false
    private var cancel: (() -> Unit)? = null
    // Last frame of each view: shown at once on a switch, so a tap shows up at the next 1 Hz slot instead of
    // after the new child has started and got its data (re-taps were skipping views). Saved when the view is
    // left, and only if it was up long enough to have data: tapping past it keeps the previous good frame.
    private val lastFrame = HashMap<String, RemoteViews>()
    private var currentId: String? = null
    private var startedAt = 0L
    // Newest frame of the current child; reaches the screen only once [held] is over.
    private var latest: RemoteViews? = null
    private var held = false

    /** Until the child's first frame is let through, a view never seen before leaves the previous one on screen. */
    fun start(id: String, child: SinkView, context: Context, config: ViewConfig) {
        stop()
        val proxy = synchronized(lock) {
            if (closed) return
            lastFrame[id]?.let { frames.value = it }
            held = true
            currentId = id
            startedAt = now()
            Proxy(++gen)
        }
        try {
            child.startInto(context, config, proxy)
        } catch (e: Exception) {
            Timber.e(e, "CAROUSEL child start failed")
        }
    }

    /** End of the start-up hold: shows what the child has drawn so far, and from now on every frame. */
    fun release() = synchronized(lock) {
        held = false
        if (!closed) latest?.let { frames.value = it }
    }

    /** The child has drawn nothing: say so, instead of leaving the previous view or old numbers that look live. */
    fun showSearching() = synchronized(lock) {
        if (!closed && currentId != null && latest == null) frames.value = SEARCHING_TEXT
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
        val c = synchronized(lock) {
            gen++
            val id = currentId
            val frame = latest
            latest = null
            if (id != null && frame != null && now() - startedAt >= Delay.VIEW_UPDATE.time) lastFrame[id] = frame
            currentId = null
            cancel.also { cancel = null }
        }
        try { c?.invoke() } catch (e: Exception) { Timber.e(e, "CAROUSEL child cancel failed") }
    }

    private inner class Proxy(private val g: Int) : ViewSink {
        override val standalone get() = false
        override val shown get() = this@ChildSlot.shown // its own type is not on the page, the carousel is

        override fun onNext(event: ViewEvent) = Unit // the carousel owns header/stream state

        override fun updateView(view: RemoteViews) {
            val current = synchronized(lock) {
                (g == gen && !closed).also { if (it) { latest = view; if (!held) frames.value = view } }
            }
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
    private val tracker: RouteTracker,
    private val resolveChild: (String) -> SinkView?,
) : DataTypeImpl("kcustomfield", datatype) {

    private val glance = GlanceRemoteViews()

    private fun viewsOf(settings: List<CarouselSettings>): List<String> =
        filterCarouselViews(settings.getOrNull(carouselIndex)?.views.orEmpty()).filter { resolveChild(it) != null }

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val sink = EmitterSink(emitter, config, typeId)
        Timber.d("CAROUSEL startView $dataTypeId preview=${config.preview}")
        // Per invocation: the SDK may cancel the previous view after this one started.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("CAROUSEL", carouselIndex, config.preview)
        val pacer = ViewPacer()
        val frames = MutableStateFlow<Any?>(null)
        val slot = ChildSlot(frames, diagKey, sink.shown)
        val scope = CoroutineScope(fieldDispatcher + Job())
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

        val nextLabel = context.getString(R.string.carousel_next)
        val views = context.streamCarouselSettings()
            .map { viewsOf(it) }
            .distinctUntilChanged()
            .onEach { CarouselState.setCount(carouselIndex, it.size) }
            // A view that draws the ridden part may first be shown late in the ride: track from the start, as when it is a field.
            .onEach { if (!config.preview && it.any(ROUTE_VIEWS::contains)) tracker.start() }

        // Child switching: one child at a time, restarted only when the shown view id changes.
        scope.launch {
            combine(views, CarouselState.index(carouselIndex)) { list, index ->
                list.getOrNull(if (config.preview) 0 else carouselClamp(index, list.size)) ?: ""
            }
                .distinctUntilChanged()
                .retryWhen { cause, attempt -> retryOrStop(cause, attempt) }
                .catch { e -> Timber.e(e, "CAROUSEL views flow error") }
                .collectLatest { id ->
                    val child = resolveChild(id)
                    Timber.d("CAROUSEL $dataTypeId -> '$id'")
                    if (!config.preview) Diag.carousel { "SHOW $diagKey -> $id" }
                    if (config.preview) {
                        // Bases keep one previewScope per instance: a shared child would cancel another preview.
                        frames.value = if (child == null) EmptyFrame else
                            "${context.getString(carouselTitleRes(carouselIndex))}\n${context.getString(carouselViewLabel(id))}"
                    } else if (child == null) slot.showEmpty() else {
                        slot.start(id, child, context, config)
                        delay(HOLD_MS)
                        slot.release()
                        delay(SEARCHING_MS - HOLD_MS)
                        slot.showSearching()
                    }
                }
        }

        // Auto-advance; never from the preview, which shares the live index.
        if (!config.preview) scope.launch {
            combine(
                context.streamCarouselSettings().map {
                    val s = it.getOrNull(carouselIndex)
                    Triple(carouselAutoMs(s?.autoTime?.time ?: 0L), viewsOf(it).size, s?.isextratime == true)
                }.distinctUntilChanged(),
                CarouselState.index(carouselIndex),
            ) { auto, index -> auto to index }
                .retryWhen { cause, attempt -> retryOrStop(cause, attempt) }
                .catch { e -> Timber.e(e, "CAROUSEL auto flow error") }
                .collectLatest { (auto, observed) ->
                    val (time, size, extraFirst) = auto
                    if (time > 0 && size > 1) {
                        delay(carouselStayMs(time, extraFirst, observed, size))
                        // Two live views of this carousel both wake here; only the first may advance.
                        CarouselState.stepIf(carouselIndex, observed, +1, SystemClock.elapsedRealtime())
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
                    val view = compose(context, frame, config.preview, nextLabel)
                    if (isCancelled.get()) return@collect
                    sink.send(view)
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
        delay(carouselRetryDelayMs(attempt))
        return true
    }

    private suspend fun compose(context: Context, frame: Any, preview: Boolean, nextLabel: String): RemoteViews {
        val inner = frame as? RemoteViews ?: withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) {
                NotSupported(frame as? String ?: context.getString(R.string.carousel_empty), 21)
            }.remoteViews
        }
        // Every frame (texts too) is nested in a plain layout under the tap layer: without it, taps
        // on a text were lost. Never nest Glance in Glance (see carousel_frame.xml).
        return RemoteViews(context.packageName, R.layout.carousel_frame).apply {
            addView(R.id.carousel_content, inner)
            if (!preview) {
                setOnClickPendingIntent(R.id.carousel_tap, CarouselTapReceiver.pendingIntent(context, carouselIndex))
                setContentDescription(R.id.carousel_tap, nextLabel)
            }
        }
    }
}
