package com.enderthor.kCustomField.datatype

import android.content.Context
import com.enderthor.kCustomField.extensions.slopeZones
import com.enderthor.kCustomField.extensions.getZone
import androidx.core.content.ContextCompat
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.glance.layout.width
import androidx.glance.layout.size
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.layout.height
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.streamClimbProfileSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamUserProfile
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.HardwareType
import io.hammerhead.karooext.models.OnNavigationState.NavigationState
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.floor
import kotlin.math.roundToInt

private enum class ProfileMode { NO_ROUTE, LOADING, PROFILE, TEXT }

private data class ProfileCfg(val settings: ClimbProfileSettings, val general: GeneralSettings, val profile: UserProfile)

/** Route data for one view; a new instance only when something in it changed (identity dedups re-emits). */
private sealed interface RouteInfo
private object NoRoute : RouteInfo
private object LoadingRoute : RouteInfo
private class ReadyRoute(
    val gen: Int,
    val blocks: List<ProfileBlock>,
    val climbs: List<ClimbSpan>,
    val routeDistance: Double,
    val rejoining: Boolean,
) : RouteInfo

private data class RouteKey(val polyline: String, val reversed: Boolean, val routeDistance: Double, val blockMeters: Int)

/** Everything displayed. Equal frames are skipped (no compose, no updateView). */
private data class ProfileFrame(
    val mode: ProfileMode,
    val key: ProfileFrameKey?,
    val nextStartM: Double?,
    val overlay: ClimbOverlay,
    val grade: Double?,
    val inClimb: Boolean,
    val strip: List<Any>,
    val cfg: ProfileCfg?,
) {
    // Not part of equality: the key already captures what the bitmap shows.
    var window: ProfileWindow? = null
}

private val NUMBER_FIELDS = listOf(
    KarooAction.SLOPE, KarooAction.DISTANCE_TO_TOP,
    KarooAction.ELEVATION_TO_TOP, KarooAction.DISTANCE_REMAIN,
).map { DoubleFieldType(it, false) }

/** Raw metric value in SI units (m, %, m/h); null when not streaming or the payload is empty, never 0 for missing. */
internal fun climbRawValue(state: Any?, action: KarooAction): Double? =
    (state as? StreamState.Streaming)?.takeIf { s ->
        val values = s.dataPoint.values
        // Optional in the SDK, next to other fields (navigation state, on route): convertValue would show one of those.
        if (action == KarooAction.DISTANCE_REMAIN) DataType.Field.DISTANCE_TO_DESTINATION in values else values.isNotEmpty()
    }?.let {
        convertValue(it, "none", UserProfile.PreferredUnit.UnitType.METRIC, action.action)
    }?.takeIf { it.isFinite() }

private const val NAV_FALLBACK_MS = 5000L

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class CustomClimbProfileType(
    private val karooSystem: KarooSystemService,
    datatype: String,
    private val index: Int,
    // Service-scoped navigation state (null = no event yet), fed by one live consumer in the extension.
    private val navigation: StateFlow<NavigationState?>,
) : DataTypeImpl("kcustomfield", datatype), SinkView {

    private val glance = GlanceRemoteViews()
    private val refreshTime: Long
        get() = when (karooSystem.hardwareType) {
            HardwareType.K2 -> RefreshTime.MID.time
            else -> RefreshTime.HALF.time
        }.coerceAtLeast(100L)

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) =
        startInto(context, config, EmitterSink(emitter))

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) {
        Timber.d("CLIMBPROFILE startView $dataTypeId preview=${config.preview} size=${config.viewSize}")
        // Per invocation: the SDK may cancel the previous view after this one started.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("CLIMBPROFILE", index, config.preview)
        val scope = CoroutineScope(Dispatchers.IO + Job())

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
                Timber.d("CLIMBPROFILE setCancellable $dataTypeId")
                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                scope.cancel()
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Timber.e(e, "CLIMBPROFILE cancel error")
            }
        }

        val renderer = ClimbProfileRenderer()
        // Runs after the last render finished (children complete first); release only drops refs.
        scope.coroutineContext[Job]?.invokeOnCompletion { renderer.release() }
        if (!isCancelled.get()) Diag.fieldStart(diagKey, "grid=${config.gridSize} text=${config.textSize} size=${config.viewSize}")
        try {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
        } catch (e: Exception) {
            Timber.e(e, "CLIMBPROFILE graphic config failed")
        }

        val layout = climbLayout(config.viewSize.first, config.viewSize.second)
        val pacer = sink.newPacer()

        if (config.preview) {
            scope.launch {
                try {
                    val settings = context.streamClimbProfileSettings().first().getOrNull(index) ?: ClimbProfileSettings(index)
                    val view = previewView(context, settings, layout, renderer)
                    if (!isCancelled.get()) sink.updateView(view)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "CLIMBPROFILE preview error $dataTypeId")
                }
            }
            return
        }

        val cfgFlow = combine(
            context.streamClimbProfileSettings().map { it.getOrNull(index) ?: ClimbProfileSettings(index) },
            context.streamGeneralSettings(),
            karooSystem.streamUserProfile(),
        ) { s, g, u -> ProfileCfg(s, g, u) }.distinctUntilChanged()

        // Per-view state, touched only by the pipeline coroutine. routeGen survives cfg restarts so a
        // new route never reuses an old route's ProfileFrameKey.routeKey.
        var routeGen = 0
        var posGen = -1
        var lastGoodPos: Double? = null

        fun routeFlow(blockMeters: Int): Flow<RouteInfo> {
            var key: RouteKey? = null
            var points: List<ProfilePoint> = emptyList()
            var blocks: List<ProfileBlock> = emptyList()
            var climbsIn: List<NavigationState.Climb>? = null
            var climbs: List<ClimbSpan> = emptyList()
            var ready: ReadyRoute? = null
            return merge(
                navigation.filterNotNull(),
                // null = still no navigation event after NAV_FALLBACK_MS: assume no route.
                flow<NavigationState?> { delay(NAV_FALLBACK_MS); if (navigation.value == null) emit(null) },
            )
                .mapNotNull { s ->
                    if (s == null) return@mapNotNull NoRoute
                    if (s !is NavigationState.NavigatingRoute) {
                        key = null; points = emptyList(); blocks = emptyList(); climbsIn = null; ready = null
                        return@mapNotNull NoRoute
                    }
                    // Early emits lack the elevation: "not computed yet", not "flat".
                    val poly = s.routeElevationPolyline
                    if (poly.isNullOrEmpty()) return@mapNotNull LoadingRoute
                    val k = RouteKey(poly, s.reversed, s.routeDistance, blockMeters)
                    if (k != key) {
                        try {
                            val decoded = decodeElevationPolyline(poly)
                            points = if (s.reversed) reverseProfile(decoded, s.routeDistance) else decoded
                            blocks = toBlocks(points, blockMeters)
                        } catch (e: Exception) {
                            // A bad polyline must not restart the whole pipeline in a loop.
                            Timber.e(e, "CLIMBPROFILE elevation polyline decode failed")
                            points = emptyList(); blocks = emptyList()
                        }
                        key = k; climbsIn = null; ready = null
                        routeGen++
                        Timber.d("CLIMBPROFILE route decoded: ${points.size} points, ${blocks.size} blocks, reversed=${s.reversed}")
                    }
                    if (blocks.isEmpty()) return@mapNotNull LoadingRoute
                    if (s.climbs != climbsIn) {
                        climbsIn = s.climbs
                        val spans = s.climbs.map { ClimbSpan(it.startDistance, it.length) }
                        val karoo = if (s.reversed) orientClimbs(spans, points, s.routeDistance) else spans
                        // The Karoo only flags climbs above its size threshold; detect smaller ones from the profile.
                        climbs = withDetectedClimbs(karoo, detectClimbs(blocks))
                        ready = null
                    }
                    val rejoining = s.rejoinDistance != null
                    ready?.takeIf { it.rejoining == rejoining }
                        ?: ReadyRoute(routeGen, blocks, climbs, s.routeDistance, rejoining).also { ready = it }
                }
                // Start as "loading", not "no route": no "Sin ruta" flash on start or carousel switch.
                // In a carousel with the route already known, nothing: its cached frame stays until the profile is drawn.
                .onStart { if (sink.standalone || navigation.value == null) emit(LoadingRoute) }
                .distinctUntilChanged { a, b -> a === b }
        }

        fun buildFrame(cfg: ProfileCfg, route: RouteInfo, states: List<Any>): ProfileFrame {
            val grade = climbRawValue(states[0], KarooAction.SLOPE)?.let { (it * 10).roundToInt() / 10.0 } // as shown: jitter below a tenth must not redraw
            val dtt = climbRawValue(states[1], KarooAction.DISTANCE_TO_TOP)
            val ett = climbRawValue(states[2], KarooAction.ELEVATION_TO_TOP)
            val dtd = climbRawValue(states[3], KarooAction.DISTANCE_REMAIN)
            val imperial = cfg.profile.preferredUnit.distance == UserProfile.PreferredUnit.UnitType.IMPERIAL
            val strip = if (layout.stripH == 0) emptyList() else states.subList(NUMBER_FIELDS.size, states.size).toList()
            if (route !is ReadyRoute) {
                val overlay = climbOverlay(grade, null, null, false, null, null, null, null, imperial)
                val mode = if (route === LoadingRoute) ProfileMode.LOADING else ProfileMode.NO_ROUTE
                return ProfileFrame(mode, null, null, overlay, grade, false, strip, cfg)
            }
            if (route.gen != posGen) { posGen = route.gen; lastGoodPos = null }
            // Untrusted while rejoining or without a live distance: keep the last good position, marker dimmed.
            // The Karoo streams 0 before the route is computed: 0 is not "at the finish".
            val trusted = isTrustedRemaining(route.rejoining, dtd)
            if (trusted && dtd != null) lastGoodPos = (route.routeDistance - dtd).coerceIn(0.0, route.routeDistance)
            val pos = lastGoodPos ?: 0.0
            // On a climb when the Karoo streams a distance to the top (as KClimb decides), else by the climb list.
            val climb = currentClimb(route.climbs, route.blocks, lastGoodPos, dtt)
            val inClimb = climb != null
            Diag.climbProfile { "pos=${lastGoodPos?.roundToInt()} dtt=${dtt?.roundToInt()} climbs=${route.climbs.size} -> ${climb?.let { "${it.startM.roundToInt()}+${it.lengthM.roundToInt()}" } ?: "none"}" }
            val bm = cfg.settings.blockMeters
            val window = when {
                inClimb -> climbWindow(route.blocks, climb!!, pos)
                // Off-climb the window starts at the rider: snap it to the block so the bitmap redraws once per block.
                cfg.settings.showRouteOffClimb ->
                    profileWindow(route.blocks, emptyList(), floor(pos / bm) * bm, route.routeDistance, true)
                else -> null
            }
            val next = nextBlock(route.blocks, pos, if (inClimb && window != null) window.toM else Double.MAX_VALUE)
            // A climb the Karoo did not flag has no "to the top" streams: compute them from the profile.
            val top = climb?.let { it.startM + it.lengthM }
            val dttOrProfile = dtt?.takeIf { it > 0 } ?: top?.let { it - pos }
            val ettOrProfile = ett?.takeIf { it > 0 } ?: top?.let { gainBetween(route.blocks, pos, it) }
            // On a climb, the route's grade where the rider is when the live grade is missing or exactly 0
            // (no barometer, replays): the Karoo's climb panel also shows the section grade.
            val shownGrade = (if (inClimb && (grade == null || kotlin.math.abs(grade) < 0.05)) gradeAt(route.blocks, pos)?.let { (it * 10).roundToInt() / 10.0 } ?: grade else grade)
            val overlay = climbOverlay(shownGrade, null, null, inClimb, dttOrProfile, ettOrProfile, dtd.takeIf { trusted }, remainingGainM(route.blocks, pos), imperial)
            if (window == null) return ProfileFrame(ProfileMode.TEXT, null, null, overlay, shownGrade, inClimb, strip, cfg)
            val key = ProfileFrameKey(window.fromM, window.toM, markerPx(window, layout.width), layout.width, layout.height, bm, route.gen, !trusted)
            return ProfileFrame(ProfileMode.PROFILE, key, next?.let { (pos + it.metresUntil).roundToInt().toDouble() }, overlay, shownGrade, inClimb, strip, cfg)
                .also { it.window = window }
        }

        scope.launch {
            cfgFlow
                .flatMapLatest { cfg ->
                    val actions = cfg.settings.stripActions()
                    Diag.fieldConfig(diagKey, actions, "block=${cfg.settings.blockMeters} offclimb=${cfg.settings.showRouteOffClimb}")
                    val stripFields = if (layout.stripH == 0) emptyList() else actions.map { DoubleFieldType(it, false) }
                    val headwind = if (stripFields.any { it.kaction.name == "HEADWIND" } && cfg.general.isheadwindenabled)
                        createHeadwindFlow(karooSystem, refreshTime) else flowOf(StreamHeadWindData(0.0, 0.0))
                    val fieldFlows = (NUMBER_FIELDS + stripFields).map {
                        karooSystem.getFieldFlow(it, headwind, cfg.general, isCancelledProvider = { isCancelled.get() })
                    }
                    combine(routeFlow(cfg.settings.blockMeters), combine(fieldFlows) { it.toList() }) { route, states ->
                        buildFrame(cfg, route, states)
                    }
                }
                .retryWhen { cause, attempt ->
                    Timber.w(cause, "CLIMBPROFILE flow error $dataTypeId, retry $attempt")
                    retryOrStop(cause, attempt)
                }
                .distinctUntilChanged()
                .onEach { Diag.input(diagKey) }
                .conflate()
                .catch { e -> Timber.e(e, "CLIMBPROFILE flow stopped $dataTypeId") }
                .collect { frame ->
                    try {
                        pacer.awaitSlot()
                        if (isCancelled.get()) return@collect
                        Diag.renderStart(diagKey)
                        val view = composeFrame(context, frame, layout, renderer)
                        if (isCancelled.get()) return@collect
                        sink.updateView(view)
                        pacer.mark()
                        Diag.rendered(diagKey)
                        pacer.awaitSlot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "CLIMBPROFILE render error $dataTypeId") // keep the last frame
                    }
                }
        }
    }

    private suspend fun retryOrStop(cause: Throwable, attempt: Long): Boolean {
        if (cause is CancellationException) return false
        delay(carouselRetryDelayMs(attempt))
        return true
    }

    private suspend fun previewView(
        context: Context, settings: ClimbProfileSettings, layout: ClimbLayout, renderer: ClimbProfileRenderer,
    ): RemoteViews {
        var elev = 600.0
        val blocks = PREVIEW_GRADES.mapIndexed { i, g ->
            ProfileBlock(i * 100.0, 100.0, g, elev).also { elev += g }
        }
        val window = ProfileWindow(blocks, 0.0, blocks.size * 100.0, 350.0, true)
        val strip = if (layout.stripH == 0) emptyList() else settings.stripActions().mapIndexed { i, a ->
            StreamState.Streaming(DataPoint(a.action, mapOf(DataType.Field.SINGLE to PREVIEW_STRIP[i])))
        }
        val overlay = climbOverlay(7.5, 1150.0, NextBlock(PREVIEW_GRADES[4], 50.0), true, 650.0, 52.0, null, null, false)
        val frame = ProfileFrame(ProfileMode.PROFILE, null, null, overlay, 7.5, true, strip, null).also { it.window = window }
        return composeFrame(context, frame, layout, renderer, previewActions = settings.stripActions())
    }

    private suspend fun composeFrame(
        context: Context, frame: ProfileFrame, layout: ClimbLayout, renderer: ClimbProfileRenderer,
        previewActions: List<KarooAction>? = null,
    ): RemoteViews {
        val cfg = frame.cfg
        val white = TextDayNight // day/night text, like the other KDouble fields
        // Strip cells: same formatting and colours as the triple field's small cells.
        val cells = if (frame.strip.isEmpty()) emptyList() else if (cfg == null) {
            frame.strip.mapIndexed { i, st ->
                val f = DoubleFieldType(previewActions!![i], false)
                TripleCell((st as StreamState.Streaming).dataPoint.singleValue ?: 0.0, 0.0, f, white, white, st)
            }
        } else {
            val fields = cfg.settings.stripActions().map { DoubleFieldType(it, false) }
            frame.strip.mapIndexed { i, st ->
                val (value, iconColor, zoneColor, _, valueRight) =
                    getFieldState(st, fields[i], context, cfg.profile, cfg.general.ispalettezwift)
                TripleCell(value, valueRight, fields[i], iconColor, zoneColor, st as? StreamState)
            }
        }
        val general = cfg?.general ?: GeneralSettings()
        val message = when (frame.mode) {
            ProfileMode.NO_ROUTE -> context.getString(R.string.climb_profile_no_route)
            ProfileMode.LOADING -> context.getString(R.string.climb_profile_loading)
            else -> null
        }
        // Grade on the official Karoo grade colours.
        val gradeColor = frame.grade?.let { getZone(slopeZones, it) }?.let { z ->
            if (general.ispalettezwift) ContextCompat.getColor(context, z.colorZwift)
            else com.enderthor.kCustomField.extensions.graphicZoneColor(context, z)
        }
        // Distance and climbing left: to the top on a climb, to the end off it.
        val stats = if (message != null) emptyList() else listOf(frame.overlay.dist, frame.overlay.elev)
        val texts = ProfileTexts(
            frame.overlay.grade.replace("%", " %"), gradeColor, stats,
            cells.mapIndexed { i, it ->
                val wind = frame.strip[i] as? StreamHeadWindData // not a StreamState: it would read as 0
                it.field.kaction.icon to if (wind != null && cfg != null)
                    convertWindSpeed(wind.windSpeed, cfg.profile.preferredUnit.distance).roundToInt().toString()
                else stripCellNumber(it, general.distanceWithDecimals)
            }, message,
        )
        val bitmaps = renderer.render(context, layout, frame.window, frame.nextStartM, texts,
            frame.key?.dimmed == true, frame.key?.blockMeters ?: 100, general.ispalettezwift)

        return withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) {
                PaintedField(bitmaps, (listOf(frame.overlay.grade) + stats).joinToString())
            }.remoteViews
        }
    }

    private companion object {
        val PREVIEW_GRADES = listOf(4.0, 6.0, 7.5, 9.0, 6.5, 11.0, 8.0, 12.5, 7.0, 5.0)
        val PREVIEW_STRIP = listOf(245.0, 152.0, 88.0)
    }
}
