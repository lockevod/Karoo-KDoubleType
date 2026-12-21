package com.enderthor.kCustomField.datatype

import android.content.Context
import com.enderthor.kCustomField.extensions.slopeZones
import com.enderthor.kCustomField.extensions.getZone
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.layout.width
import androidx.glance.layout.size
import androidx.glance.ColorFilter
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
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
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private enum class ProfileMode { NO_ROUTE, LOADING, PROFILE, TEXT }

private data class ProfileCfg(val settings: ClimbProfileSettings, val general: GeneralSettings, val profile: UserProfile)

/** Slot split: data header, profile bitmap, metric strip (0 px when the slot is small) at the bottom. */
private data class ProfileGeometry(
    val bmpW: Int, val bmpH: Int, val stripPx: Int, val density: Float, val profileH: Int, val headerPx: Int,
) {
    val small get() = stripPx == 0
}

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
    /** On a climb: grades of the next sections, shown as coloured boxes under the graph. */
    val sections: List<Double> = emptyList(),
) {
    // Not part of equality: the key already captures what the bitmap shows.
    var window: ProfileWindow? = null
}

private val NUMBER_FIELDS = listOf(
    KarooAction.SLOPE, KarooAction.AVERAGE_VAM, KarooAction.DISTANCE_TO_TOP,
    KarooAction.ELEVATION_TO_TOP, KarooAction.DISTANCE_REMAIN,
).map { DoubleFieldType(it, false) }

// Bitmaps travel by Binder in every updateView: cap the pixels (~240 KB in RGB_565), the Image scales it up.
private const val MAX_BITMAP_PIXELS = 120_000.0
private const val SMALL_SLOT_PX = 140
/** Raw metric value in SI units (m, %, m/h); null when not streaming or the payload is empty, never 0 for missing. */
internal fun climbRawValue(state: Any?, action: KarooAction): Double? =
    (state as? StreamState.Streaming)?.takeIf { it.dataPoint.values.isNotEmpty() }?.let {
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
    private val isKaroo = karooSystem.hardwareType == HardwareType.KAROO
    private val refreshTime: Long
        get() = when (karooSystem.hardwareType) {
            HardwareType.K2 -> RefreshTime.MID.time
            else -> RefreshTime.HALF.time
        }.coerceAtLeast(100L)
    @Volatile private var cachedBaseBitmap: Bitmap? = null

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

        val geom = geometry(config, context.resources.displayMetrics.density)
        val baseBitmap = cachedBaseBitmap
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.circle).also { cachedBaseBitmap = it }
        val pacer = ViewPacer()

        if (config.preview) {
            scope.launch {
                try {
                    val settings = context.streamClimbProfileSettings().first().getOrNull(index) ?: ClimbProfileSettings(index)
                    val view = previewView(context, settings, geom, renderer, baseBitmap)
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
                .onStart { emit(LoadingRoute) }
                .distinctUntilChanged { a, b -> a === b }
        }

        fun buildFrame(cfg: ProfileCfg, route: RouteInfo, states: List<Any>): ProfileFrame {
            val grade = climbRawValue(states[0], KarooAction.SLOPE)
            val vam = climbRawValue(states[1], KarooAction.AVERAGE_VAM)
            val dtt = climbRawValue(states[2], KarooAction.DISTANCE_TO_TOP)
            val ett = climbRawValue(states[3], KarooAction.ELEVATION_TO_TOP)
            val dtd = climbRawValue(states[4], KarooAction.DISTANCE_REMAIN)
            val imperial = cfg.profile.preferredUnit.distance == UserProfile.PreferredUnit.UnitType.IMPERIAL
            val strip = if (geom.small) emptyList() else states.subList(NUMBER_FIELDS.size, states.size).toList()
            if (route !is ReadyRoute) {
                val overlay = climbOverlay(grade, vam, null, false, null, null, null, null, imperial)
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
            val climb = currentClimb(route.climbs, route.blocks, pos, dtt)
            val inClimb = climb != null
            Diag.climbProfile { "pos=${pos.roundToInt()} dtt=${dtt?.roundToInt()} climbs=${route.climbs.size} -> ${climb?.let { "${it.startM.roundToInt()}+${it.lengthM.roundToInt()}" } ?: "none"}" }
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
            val shownGrade = if (inClimb && (grade == null || kotlin.math.abs(grade) < 0.05)) gradeAt(route.blocks, pos) ?: grade else grade
            val overlay = climbOverlay(shownGrade, vam, next, inClimb, dttOrProfile, ettOrProfile, dtd.takeIf { trusted }, remainingGainM(route.blocks, pos), imperial)
            if (window == null) return ProfileFrame(ProfileMode.TEXT, null, null, overlay, shownGrade, inClimb, strip, cfg)
            val key = ProfileFrameKey(window.fromM, window.toM, markerPx(window, geom.bmpW), geom.bmpW, geom.bmpH, bm, route.gen, !trusted)
            // Section grades rounded to 0.1 so the frame only changes when a box would.
            val sections = if (climb == null) emptyList() else
                sectionsAhead(route.blocks, pos, climb.startM + climb.lengthM, climbSectionM(window.toM - window.fromM, bm.toDouble()) * 2)
                    .map { kotlin.math.round(it * 10.0) / 10.0 }
            return ProfileFrame(ProfileMode.PROFILE, key, next?.let { pos + it.metresUntil }, overlay, shownGrade, inClimb, strip, cfg, sections)
                .also { it.window = window }
        }

        scope.launch {
            var lastKey: ProfileFrameKey? = null
            var lastNext: Double? = null
            var bitmap: Bitmap? = null
            cfgFlow
                .flatMapLatest { cfg ->
                    val actions = cfg.settings.stripActions()
                    Diag.fieldConfig(diagKey, actions, "block=${cfg.settings.blockMeters} offclimb=${cfg.settings.showRouteOffClimb}")
                    val stripFields = if (geom.small) emptyList() else actions.map { DoubleFieldType(it, false) }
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
                        val window = frame.window
                        val key = frame.key
                        if (key != null && window != null && (key != lastKey || frame.nextStartM != lastNext || bitmap == null)) {
                            val nb = frame.nextStartM?.let { NextBlock(0.0, it - window.posM) }
                            bitmap = renderer.render(context, window, nb, geom.bmpW, geom.bmpH, key.dimmed)
                            lastKey = key
                            lastNext = frame.nextStartM
                        }
                        val view = composeFrame(context, frame, if (key != null) bitmap else null, geom, baseBitmap)
                        if (isCancelled.get()) return@collect
                        sink.updateView(view)
                        pacer.mark()
                        Diag.rendered(diagKey)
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

    private fun geometry(config: ViewConfig, density: Float): ProfileGeometry {
        val (w, h) = config.viewSize
        val stripPx = if (h < SMALL_SLOT_PX) 0 else (h * 0.27).roundToInt().coerceIn(52, 100)
        // Data sit in a header above the graph instead of on top of it (they hid most of the profile).
        val headerPx = ((h - stripPx) * 0.5).roundToInt().coerceAtLeast(0)
        val ph = (h - stripPx - headerPx).coerceAtLeast(0)
        val area = w.toDouble() * ph
        val scale = if (area <= 0) 1.0 else min(1.0, sqrt(MAX_BITMAP_PIXELS / area))
        return ProfileGeometry((w * scale).toInt(), (ph * scale).toInt(), stripPx, density.coerceAtLeast(0.1f), ph, headerPx)
    }


    private suspend fun previewView(
        context: Context, settings: ClimbProfileSettings, geom: ProfileGeometry,
        renderer: ClimbProfileRenderer, baseBitmap: Bitmap,
    ): RemoteViews {
        var elev = 600.0
        val blocks = PREVIEW_GRADES.mapIndexed { i, g ->
            ProfileBlock(i * 100.0, 100.0, g, elev).also { elev += g }
        }
        val window = ProfileWindow(blocks, 0.0, blocks.size * 100.0, 350.0, true)
        val bitmap = renderer.render(context, window, NextBlock(0.0, 50.0), geom.bmpW, geom.bmpH, false)
        val strip = if (geom.small) emptyList() else settings.stripActions().mapIndexed { i, a ->
            StreamState.Streaming(DataPoint(a.action, mapOf(DataType.Field.SINGLE to PREVIEW_STRIP[i])))
        }
        val overlay = climbOverlay(7.5, 1150.0, NextBlock(PREVIEW_GRADES[4], 50.0), true, 650.0, 52.0, null, null, false)
        val frame = ProfileFrame(ProfileMode.PROFILE, null, null, overlay, 7.5, true, strip, null)
        return composeFrame(context, frame, bitmap, geom, baseBitmap, previewActions = settings.stripActions())
    }

    private suspend fun composeFrame(
        context: Context, frame: ProfileFrame, bitmap: Bitmap?, geom: ProfileGeometry, baseBitmap: Bitmap,
        previewActions: List<KarooAction>? = null,
    ): RemoteViews {
        val cfg = frame.cfg
        val white = TextDayNight // day/night text, like the other KDouble fields
        // Strip cells: same formatting and colours as the triple field's small cells.
        var windText = ""
        var windDiff = 0
        val cells = if (frame.strip.isEmpty()) emptyList() else if (cfg == null) {
            frame.strip.mapIndexed { i, st ->
                val f = DoubleFieldType(previewActions!![i], false)
                TripleCell((st as StreamState.Streaming).dataPoint.singleValue ?: 0.0, 0.0, f, white, white, st)
            }
        } else {
            val fields = cfg.settings.stripActions().map { DoubleFieldType(it, false) }
            frame.strip.firstOrNull { it is StreamHeadWindData }?.let { it as StreamHeadWindData }?.let {
                windDiff = it.diff.roundToInt()
                windText = convertWindSpeed(it.windSpeed, cfg.profile.preferredUnit.distance).roundToInt().toString()
            }
            frame.strip.mapIndexed { i, st ->
                val (value, iconColor, zoneColor, _, valueRight) =
                    getFieldState(st, fields[i], context, cfg.profile, cfg.general.ispalettezwift)
                TripleCell(value, valueRight, fields[i], iconColor, zoneColor, st as? StreamState)
            }
        }
        val general = cfg?.general ?: GeneralSettings()
        val headerDp = geom.headerPx / geom.density
        val big = (headerDp * 0.75f).coerceIn(16f, 44f)
        val labelSp = (headerDp * 0.24f).coerceIn(9f, 13f)
        val message = when (frame.mode) {
            ProfileMode.NO_ROUTE -> context.getString(R.string.climb_profile_no_route)
            ProfileMode.LOADING -> context.getString(R.string.climb_profile_loading)
            else -> null
        }
        val stripDp = geom.stripPx / geom.density
        // Grade pill in the official Karoo grade colours, black text on top (readable in both themes).
        val pillColor = frame.grade?.takeIf { cfg != null }?.let { g ->
            getZone(slopeZones, g)?.let { z ->
                if (cfg!!.general.ispalettezwift) Color(ContextCompat.getColor(context, z.colorZwift)) else Color(com.enderthor.kCustomField.extensions.graphicZoneColor(context, z))
            }
        }
        val stats = if (message != null) emptyList() else if (frame.inClimb) listOf(
            R.string.climb_lbl_top to frame.overlay.dist, R.string.climb_lbl_gain to frame.overlay.elev,
            R.string.climb_lbl_time to frame.overlay.time,
        ) else listOf(
            R.string.climb_lbl_end to frame.overlay.dist, R.string.climb_lbl_gain to frame.overlay.elev,
        )

        // Number large, unit small beside it ("19.8" + "km"); one size for all cells, the largest that fits.
        val split = stats.map { (l, v) -> Triple(l, v.substringBeforeLast(' '), if (' ' in v) v.substringAfterLast(' ') else "") }
        val wDp = geom.bmpW / geom.density
        val pillDp = frame.overlay.grade.length * BOLD_DIGIT_EM * big + 14f
        val cellDp = if (split.isEmpty()) 1f else (wDp - 8f - pillDp) / split.size
        val maxChars = split.maxOfOrNull { it.second.length }?.coerceAtLeast(2) ?: 2
        val maxUnit = split.maxOfOrNull { it.third.length } ?: 0
        // Height: all the row leaves under the label (a line is ~1.2 em); width: number + small unit must fit.
        val valueSp = minOf((headerDp - labelSp * 1.25f) / 1.35f, (cellDp - maxUnit * 0.55f * labelSp - 6f) / (maxChars * BOLD_DIGIT_EM * 1.05f))
            .coerceIn(12f, 34f)

        return withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) {
                Column(modifier = GlanceModifier.fillMaxSize()) {
                    // Header: grade pill, then labelled cells (small label over a condensed value).
                    Row(modifier = GlanceModifier.fillMaxWidth().height(headerDp.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (pillColor != null) {
                            Box(modifier = GlanceModifier.cornerRadius(6.dp).background(pillColor).padding(horizontal = 5.dp)) {
                                Text(frame.overlay.grade, maxLines = 1, style = TextStyle(color = ColorProvider(Color.Black),
                                    fontSize = big.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                            }
                        } else Text(frame.overlay.grade, maxLines = 1, style = TextStyle(color = white, fontSize = big.sp,
                            fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                        split.forEach { (label, number, unit) ->
                            Column(modifier = GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(context.getString(label), maxLines = 1, style = TextStyle(color = labelGrey,
                                    fontSize = labelSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(number, maxLines = 1, style = TextStyle(color = white, fontSize = valueSp.sp,
                                        fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                                    if (unit.isNotEmpty()) Text(unit, maxLines = 1, modifier = GlanceModifier.padding(start = 1.dp),
                                        style = TextStyle(color = labelGrey, fontSize = labelSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                                }
                            }
                        }
                    }
                    // Graph: nothing drawn on top of it.
                    Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                        if (bitmap != null) {
                            Image(
                                ImageProvider(bitmap), contentDescription = null,
                                modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
                            )
                        }
                        if (message != null) {
                            Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(message, maxLines = 1, style = TextStyle(color = white, fontSize = valueSp.sp))
                            }
                        }
                        // On a climb: the next sections' grades as coloured boxes (as the Karoo's climb panel),
                        // over the solid bottom of the profile so the drawing is not squashed.
                        if (frame.sections.isNotEmpty() && message == null) {
                            val boxSp = (headerDp * 0.42f).coerceIn(11f, 18f)
                            Column(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                                Row(modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp)) {
                                    frame.sections.forEachIndexed { i, g ->
                                        if (i > 0) Spacer(modifier = GlanceModifier.width(2.dp))
                                        val z = getZone(slopeZones, g)
                                        val bg = when {
                                            z == null -> Color.LightGray
                                            cfg?.general?.ispalettezwift == true -> Color(ContextCompat.getColor(context, z.colorZwift))
                                            else -> Color(com.enderthor.kCustomField.extensions.graphicZoneColor(context, z))
                                        }
                                        Box(modifier = GlanceModifier.defaultWeight().cornerRadius(4.dp).background(bg),
                                            contentAlignment = Alignment.Center) {
                                            Text(String.format(java.util.Locale.US, "%.1f", g), maxLines = 1, style = TextStyle(
                                                color = ColorProvider(Color.Black), fontSize = boxSp.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (cells.size == 3) {
                        // Icon and value on one line (the triple layout puts the icon above and the value
                        // did not fit in this ~32 dp strip), condensed digits, dividers between cells.
                        val stripFont = (stripDp * 0.72f).coerceIn(14f, 34f)
                        val iconDp = (stripFont * 0.8f).coerceIn(14f, 26f)
                        Row(modifier = GlanceModifier.fillMaxWidth().height(stripDp.dp), verticalAlignment = Alignment.CenterVertically) {
                            cells.forEachIndexed { i, cell ->
                                if (i > 0) Box(modifier = GlanceModifier.width(1.dp).height((stripDp * 0.7f).dp).background(white)) {}
                                Row(modifier = GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Image(ImageProvider(cell.field.kaction.icon), contentDescription = null,
                                        modifier = GlanceModifier.size(iconDp.dp), colorFilter = ColorFilter.tint(white)) // text colour: metric colours were pale on white
                                    Text(" " + stripCellNumber(cell, general.distanceWithDecimals), maxLines = 1, style = TextStyle(
                                        color = white, fontSize = stripFont.sp, fontWeight = FontWeight.Bold, fontFamily = BOLD_FONT))
                                }
                            }
                        }
                    }
                }
            }.remoteViews
        }
    }

    private companion object {
        val labelGrey = androidx.glance.color.ColorProvider(day = Color.Black, night = Color.White)
        val PREVIEW_GRADES = listOf(4.0, 6.0, 7.5, 9.0, 6.5, 11.0, 8.0, 12.5, 7.0, 5.0)
        val PREVIEW_STRIP = listOf(245.0, 152.0, 88.0)
    }
}
