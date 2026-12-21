package com.enderthor.kCustomField.datatype

import android.content.Context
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

/** Slot split: profile bitmap on top, metric strip (0 px when the slot is small) at the bottom. */
private data class ProfileGeometry(val bmpW: Int, val bmpH: Int, val stripPx: Int, val density: Float, val profileH: Int) {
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
                        climbs = if (s.reversed) orientClimbs(spans, points, s.routeDistance) else spans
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
            val inClimb = route.climbs.any { pos >= it.startM && pos <= it.startM + it.lengthM }
            val bm = cfg.settings.blockMeters
            val window = when {
                inClimb -> profileWindow(route.blocks, route.climbs, pos, route.routeDistance, true)
                // Off-climb the window starts at the rider: snap it to the block so the bitmap redraws once per block.
                cfg.settings.showRouteOffClimb ->
                    profileWindow(route.blocks, emptyList(), floor(pos / bm) * bm, route.routeDistance, true)
                else -> null
            }
            val next = nextBlock(route.blocks, pos, if (inClimb && window != null) window.toM else Double.MAX_VALUE)
            val overlay = climbOverlay(grade, vam, next, inClimb, dtt, ett, dtd.takeIf { trusted }, remainingGainM(route.blocks, pos), imperial)
            if (window == null) return ProfileFrame(ProfileMode.TEXT, null, null, overlay, grade, inClimb, strip, cfg)
            val key = ProfileFrameKey(window.fromM, window.toM, markerPx(window, geom.bmpW), geom.bmpW, geom.bmpH, bm, route.gen, !trusted)
            return ProfileFrame(ProfileMode.PROFILE, key, next?.let { pos + it.metresUntil }, overlay, grade, inClimb, strip, cfg)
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
        val stripPx = if (h < SMALL_SLOT_PX) 0 else (h * 0.3).roundToInt().coerceIn(60, 110)
        val ph = (h - stripPx).coerceAtLeast(0)
        val area = w.toDouble() * ph
        val scale = if (area <= 0) 1.0 else min(1.0, sqrt(MAX_BITMAP_PIXELS / area))
        return ProfileGeometry((w * scale).toInt(), (ph * scale).toInt(), stripPx, density.coerceAtLeast(0.1f), ph)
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
        val gradeColor = if (cfg != null && frame.grade != null)
            getColorZone(context, "slopeZones", frame.grade, cfg.profile, cfg.general.ispalettezwift) else white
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
        val profileDp = geom.profileH / geom.density
        // Karoo 3 slots are ~100 dp high: the grade gets half of the profile area, the right rows a fifth.
        val big = (profileDp * 0.42f).coerceIn(20f, 48f) // leaves room for the VAM line under it
        val small = (profileDp * 0.19f).coerceIn(12f, 20f)
        val message = when (frame.mode) {
            ProfileMode.NO_ROUTE -> context.getString(R.string.climb_profile_no_route)
            ProfileMode.LOADING -> context.getString(R.string.climb_profile_loading)
            else -> null
        }
        val stripDp = geom.stripPx / geom.density
        val stripSize = if (stripDp < 50f) FieldSize.SMALL else FieldSize.MEDIUM

        return withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) {
                Column(modifier = GlanceModifier.fillMaxSize()) {
                    Box(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                        if (bitmap != null) {
                            Image(
                                ImageProvider(bitmap), contentDescription = null,
                                modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
                            )
                        }
                        Row(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp)) {
                            // Left: current grade, large and condensed, coloured by its zone; VAM under it.
                            Column(modifier = GlanceModifier.defaultWeight()) {
                                Column(modifier = GlanceModifier.cornerRadius(6.dp).background(OVERLAY_BACK).padding(horizontal = 4.dp)) {
                                    if (cfg != null && frame.grade != null) {
                                        // Zone colour as a pill with black text: pale zone colours were unreadable on a light background.
                                        Box(modifier = GlanceModifier.cornerRadius(6.dp).background(gradeColor).padding(horizontal = 4.dp)) {
                                            Text(frame.overlay.grade, maxLines = 1, style = TextStyle(color = ColorProvider(Color.Black),
                                                fontSize = big.sp, fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                        }
                                    } else Text(frame.overlay.grade, maxLines = 1, style = TextStyle(color = white, fontSize = big.sp,
                                        fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                    if (!geom.small) Text(frame.overlay.vam, maxLines = 1, style = TextStyle(color = white,
                                        fontSize = small.sp, fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                }
                            }
                            // Right: labelled rows (small grey label, bold condensed value).
                            if (message == null) {
                                Column(modifier = GlanceModifier.cornerRadius(6.dp).background(OVERLAY_BACK).padding(horizontal = 4.dp),
                                    horizontalAlignment = Alignment.End) {
                                    @Composable
                                    fun Stat(label: Int, value: String) {
                                        if (value.isEmpty()) return
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(context.getString(label), maxLines = 1, style = TextStyle(color = labelGrey,
                                                fontSize = (small * 0.7f).sp, fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                            Text(" $value", maxLines = 1, style = TextStyle(color = white, fontSize = small.sp,
                                                fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                        }
                                    }
                                    Stat(R.string.climb_lbl_next, frame.overlay.next)
                                    if (!geom.small) {
                                        if (frame.inClimb) {
                                            Stat(R.string.climb_lbl_top, frame.overlay.dist)
                                            Stat(R.string.climb_lbl_gain, frame.overlay.elev)
                                            Stat(R.string.climb_lbl_time, frame.overlay.time)
                                        } else {
                                            Stat(R.string.climb_lbl_end, frame.overlay.dist)
                                            Stat(R.string.climb_lbl_gain, frame.overlay.elev)
                                        }
                                    }
                                }
                            }
                        }
                        if (message != null) {
                            Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(message, maxLines = 1, style = TextStyle(color = white, fontSize = small.sp))
                            }
                        }
                    }
                    if (cells.size == 3) {
                        // Icon and value on one line (the triple layout puts the icon above and the value
                        // did not fit in this ~32 dp strip), condensed digits, dividers between cells.
                        val stripFont = (stripDp * 0.6f).coerceIn(14f, 32f)
                        val iconDp = (stripFont * 0.75f).coerceIn(12f, 24f)
                        Row(modifier = GlanceModifier.fillMaxWidth().height(stripDp.dp), verticalAlignment = Alignment.CenterVertically) {
                            cells.forEachIndexed { i, cell ->
                                if (i > 0) Box(modifier = GlanceModifier.width(1.dp).height((stripDp * 0.7f).dp).background(white)) {}
                                Row(modifier = GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Image(ImageProvider(cell.field.kaction.icon), contentDescription = null,
                                        modifier = GlanceModifier.size(iconDp.dp), colorFilter = ColorFilter.tint(cell.iconColor))
                                    Text(" " + stripCellNumber(cell, general.distanceWithDecimals), maxLines = 1, style = TextStyle(
                                        color = white, fontSize = stripFont.sp, fontWeight = FontWeight.Bold, fontFamily = CONDENSED))
                                }
                            }
                        }
                    }
                }
            }.remoteViews
        }
    }

    private companion object {
        /** Translucent field background behind the overlay text, so it reads over the coloured profile. */
        val CONDENSED = androidx.glance.text.FontFamily("sans-serif-condensed")
        val labelGrey = androidx.glance.color.ColorProvider(day = Color.Black, night = Color.White)
        val OVERLAY_BACK = androidx.glance.color.ColorProvider(day = Color(0x99FFFFFF.toInt()), night = Color(0x99000000.toInt()))
        val PREVIEW_GRADES = listOf(4.0, 6.0, 7.5, 9.0, 6.5, 11.0, 8.0, 12.5, 7.0, 5.0)
        val PREVIEW_STRIP = listOf(245.0, 152.0, 88.0)
    }
}
