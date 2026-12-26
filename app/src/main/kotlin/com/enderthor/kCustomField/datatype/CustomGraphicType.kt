package com.enderthor.kCustomField.datatype

import android.content.Context
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.datatype.coupling.CouplingHub
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.extensions.graphicZoneColor
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamPowerHrSettings
import com.enderthor.kCustomField.extensions.streamUserProfile
import com.enderthor.kCustomField.extensions.zones
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.BatteryStatus
import io.hammerhead.karooext.models.OnNavigationState.NavigationState
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

internal data class GraphicCfg(val settings: PowerHrSettings, val general: GeneralSettings, val profile: UserProfile)

/** Graphic fields: one or two main values with their gauges, over three secondary metrics. Coupling is read straight from [CouplingHub], not through getFieldFlow. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class CustomGraphicType(
    private val karooSystem: KarooSystemService,
    datatype: String,
    val kind: Kind,
    private val navigation: StateFlow<NavigationState?>,
    private val tracker: RouteTracker? = null,
) : DataTypeImpl("kcustomfield", datatype), SinkView {

    enum class Kind { POWER, HR, POWER_HR, SPEED, SPEED_DISTANCE, GEARS }

    private val glance = GlanceRemoteViews()

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) =
        startInto(context, config, EmitterSink(emitter, config, typeId))

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) {
        // Per invocation: the SDK may cancel the previous view after this one started.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("GRAPHIC", kind.ordinal, config.preview)
        val scope = CoroutineScope(fieldDispatcher + Job())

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
                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                scope.cancel()
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Timber.e(e, "GRAPHIC cancel error")
            }
        }

        if (!isCancelled.get()) Diag.fieldStart(diagKey, "kind=$kind size=${config.viewSize}")
        try {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
        } catch (e: Exception) {
            Timber.e(e, "GRAPHIC graphic config failed")
        }

        val (w, h) = config.viewSize
        val nCells = secondaryCount(w, h, pair = kind == Kind.POWER_HR || kind == Kind.SPEED_DISTANCE)
        val pacer = sink.newPacer()
        val renderer = GraphicRenderer()
        scope.coroutineContext[Job]?.invokeOnCompletion { renderer.release() }

        if (config.preview) {
            scope.launch {
                try {
                    val view = compose(context, renderer, previewFrame(context, nCells), w, h)
                    if (!isCancelled.get()) sink.send(view)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "GRAPHIC preview error $dataTypeId")
                }
            }
            return
        }

        val cfgFlow = combine(
            context.streamPowerHrSettings(),
            context.streamGeneralSettings(),
            karooSystem.streamUserProfile(),
        ) { s, g, u -> GraphicCfg(s, g, u) }.distinctUntilChanged()

        // Only what the coupling cell shows: engine status changes must not re-render.
        val coupling = CouplingHub.snapshot
            .map { CouplingSnapshot.EMPTY.copy(state = it.state, percent = it.percent, band = it.band) }
            .distinctUntilChanged()

        tracker?.start()
        val route = if (kind != Kind.SPEED_DISTANCE) flowOf(null) else combine(navigation, tracker?.position ?: flowOf(null)) { n, p ->
            (n as? NavigationState.NavigatingRoute)?.let { r ->
                val own = p?.takeIf { it.route == r.routeId() }
                RouteLength(r.routeDistance, r.rejoinDistance != null, own?.ridden, own?.posM, own?.lost == true, own?.atMs ?: 0)
            }
        }.distinctUntilChanged()

        scope.launch {
            var lastSent: GraphicFrame? = null
            cfgFlow
                .flatMapLatest { cfg ->
                    val secondaries = secondaryActions(cfg.settings).take(nCells)
                    // One subscription per distinct metric (no double W′ integration when it is also a secondary).
                    val actions = (mainActions(cfg.settings) + secondaries +
                        (if (kind == Kind.SPEED_DISTANCE) withoutRoute(secondaries) else emptyList()))
                        .filter { it != KarooAction.COUPLING }.distinct()
                    Diag.fieldConfig(diagKey, actions, "kind=$kind")
                    // Zone colours change only with the config/profile: resolved here, not per frame.
                    val power = segmentsOf(context, cfg.profile.powerZones, cfg.general.ispalettezwift)
                    val hr = segmentsOf(context, cfg.profile.heartRateZones, cfg.general.ispalettezwift)
                    val noWind = flowOf(StreamHeadWindData(0.0, 0.0))
                    val flows = actions.map {
                        karooSystem.getFieldFlow(DoubleFieldType(it, false), noWind, cfg.general, context,
                            isCancelledProvider = { isCancelled.get() })
                    }
                    combine(combine(flows) { it.toList() }, coupling, route) { states, snap, r ->
                        buildFrame(context, cfg, power, hr, secondaries, actions.zip(states).toMap(), snap, r, wPrimeStarted())
                    }
                }
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) return@retryWhen false
                    Timber.w(cause, "GRAPHIC flow error $dataTypeId, retry $attempt")
                    delay(carouselRetryDelayMs(attempt))
                    true
                }
                .distinctUntilChanged()
                .whileShown(sink.shown)
                .conflate()
                .catch { e -> Timber.e(e, "GRAPHIC flow stopped $dataTypeId") }
                .collect { frame ->
                    try {
                        pacer.awaitSlot()
                        if (isCancelled.get() || frame == lastSent) return@collect
                        Diag.input(diagKey) // after the check: a skipped frame would look like a stalled render
                        Diag.renderStart(diagKey)
                        val view = compose(context, renderer, frame, w, h)
                        if (isCancelled.get()) return@collect
                        sink.send(view)
                        pacer.mark()
                        lastSent = frame
                        Diag.rendered(diagKey)
                        pacer.awaitSlot()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "GRAPHIC render error $dataTypeId") // keep the last frame
                    }
                }
        }
    }

    private fun action(name: String) = KarooAction.entries.firstOrNull { it.name == name }

    private fun powerAction(s: PowerHrSettings): KarooAction =
        action(if (kind == Kind.POWER_HR) s.combo.main else s.power.main) ?: KarooAction.POWER3s

    /** Everything the main values and their gauges read. */
    private fun mainActions(s: PowerHrSettings): List<KarooAction> = when (kind) {
        Kind.POWER -> listOfNotNull(powerAction(s), KarooAction.WPRIME_BALANCE.takeIf { s.power.showWPrime })
        Kind.HR -> listOf(KarooAction.HR)
        Kind.POWER_HR -> listOf(powerAction(s), KarooAction.HR)
        Kind.SPEED -> listOf(KarooAction.SPEED, KarooAction.AVERAGE_SPEED)
        Kind.SPEED_DISTANCE -> listOf(KarooAction.SPEED, KarooAction.AVERAGE_SPEED, KarooAction.DISTANCE,
            KarooAction.DISTANCE_REMAIN, KarooAction.DISTANCE_LAP)
        Kind.GEARS -> listOf(KarooAction.GEAR_RATIO)
    }

    private fun secondaryActions(s: PowerHrSettings): List<KarooAction> = when (kind) {
        Kind.POWER -> s.power.secondaries
        Kind.HR -> s.hr.secondaries
        Kind.POWER_HR -> s.combo.secondaries
        Kind.SPEED -> s.speed
        Kind.SPEED_DISTANCE -> s.speedDistance
        Kind.GEARS -> s.gears
    }.mapNotNull(::action)

    /** Official Karoo zone colours (as in every KDouble field), or the Zwift palette when chosen. */
    internal fun segmentsOf(context: Context, userZones: List<UserProfile.Zone>, zwift: Boolean): List<Int> =
        zones[userZones.size]?.map { if (zwift) ContextCompat.getColor(context, it.colorZwift) else graphicZoneColor(context, it) }.orEmpty()

    private fun zoneMain(value: Double?, unit: String, segments: List<Int>, userZones: List<UserProfile.Zone>): GraphicMain {
        val zone = value?.let { zoneIndexOf(it, userZones) }?.takeIf { it < segments.size }
        return GraphicMain(value?.roundToInt()?.toString() ?: "--", unit,
            if (segments.isEmpty()) emptyList()
            else listOf(ZoneGauge(segments, markerFraction(value, userZones), zone?.let { "Z${it + 1}" })))
    }

    private fun wPrime(context: Context, pct: Double?) =
        WPrimeGauge(pct?.roundToInt(), pct?.let { ContextCompat.getColor(context, wprimeBatteryColor(it)) } ?: COUPLING_RETAINED_COLOR)

    internal fun buildFrame(
        context: Context, cfg: GraphicCfg, powerSegments: List<Int>, hrSegments: List<Int>,
        secondaries: List<KarooAction>, states: Map<KarooAction, Any>, snap: CouplingSnapshot, routeLength: RouteLength? = null,
        wPrimeKnown: Boolean = true,
    ): GraphicFrame {
        val unit = cfg.profile.preferredUnit.distance
        val imperial = unit == UserProfile.PreferredUnit.UnitType.IMPERIAL
        fun raw(a: KarooAction) = climbRawValue(states[a], a)
        fun shown(a: KarooAction) = shownValue(states[a], a, unit)
        fun power() = zoneMain(raw(powerAction(cfg.settings)), "W", powerSegments, cfg.profile.powerZones)
        fun hr() = zoneMain(raw(KarooAction.HR), "bpm", hrSegments, cfg.profile.heartRateZones)
        fun speed(): GraphicMain {
            val v = shown(KarooAction.SPEED)
            val average = shown(KarooAction.AVERAGE_SPEED)
            val marker = speedBandMarker(v, average)
            return GraphicMain(oneDecimal(KarooAction.SPEED, v), if (imperial) "mph" else "km/h",
                listOf(ZoneGauge(SPEED_BANDS, marker, marker?.let { speedDelta(v, average) })))
        }
        // Without a route the Karoo streams 0 remaining, not a missing value.
        val hasRoute = (raw(KarooAction.DISTANCE_REMAIN) ?: 0.0) > 0.0
        // Whole percents: more would redraw on every fix.
        val percent = routeFraction(routeLength, raw(KarooAction.DISTANCE_REMAIN), SystemClock.elapsedRealtime())?.let { (it * 100 + 0.001f).toInt() }
        val distanceUnit = if (imperial) "mi" else "km"
        val (front, rear) = gearsOf(states[KarooAction.GEAR_RATIO])
        val ratio = gearRatio(front, rear)

        val mains = when (kind) {
            Kind.POWER -> listOf(power().let {
                if (cfg.settings.power.showWPrime) it.copy(gauges = it.gauges + wPrime(context, raw(KarooAction.WPRIME_BALANCE)?.takeIf { wPrimeKnown })) else it
            })
            Kind.HR -> listOf(hr())
            Kind.POWER_HR -> listOf(power(), hr())
            Kind.SPEED -> listOf(speed())
            Kind.SPEED_DISTANCE -> listOf(speed(), GraphicMain(
                oneDecimal(KarooAction.DISTANCE, shown(KarooAction.DISTANCE)), distanceUnit,
                listOf(if (hasRoute) ProgressGauge((percent ?: 0) / 100f, percent?.let { "$it%" } ?: "--")
                    else ProgressGauge(0f, "LAP ${oneDecimal(KarooAction.DISTANCE_LAP, shown(KarooAction.DISTANCE_LAP))} $distanceUnit")),
            ))
            Kind.GEARS -> listOf(GraphicMain(gearText(front, rear), "",
                if (front?.count == null && rear?.count == null) emptyList() else listOf(GearsGauge(front, rear))))
        }
        val shownCells = when {
            kind == Kind.SPEED_DISTANCE && !hasRoute -> withoutRoute(secondaries)
            // Known gear without teeth: there is no ratio to show, the other cells take its room.
            kind == Kind.GEARS && rear != null && ratio == null -> secondaries.filter { it != KarooAction.GEAR_RATIO }
            else -> secondaries
        }
        val zoned = kind.name !in cfg.settings.plainCells
        return GraphicFrame(mains, shownCells.map { a ->
            when (a) {
                KarooAction.COUPLING -> GraphicCell(secondaryLabel(a), couplingText(snap), couplingColor(snap).takeIf { zoned })
                KarooAction.GEAR_RATIO -> GraphicCell(secondaryLabel(a), secondaryText(a, ratio), null)
                KarooAction.GEAR_BATTERY -> shiftingBattery(states[a]).let { b ->
                    GraphicCell(secondaryLabel(a), batteryText(b), when (b) {
                        BatteryStatus.LOW -> ContextCompat.getColor(context, wprimeBatteryColor(40.0))
                        BatteryStatus.CRITICAL -> ContextCompat.getColor(context, wprimeBatteryColor(0.0))
                        else -> null
                    })
                }
                KarooAction.DISTANCE_REMAIN, KarooAction.TIMETODEST ->
                    GraphicCell(secondaryLabel(a), secondaryText(a, shown(a)?.takeIf { it > 0.0 }), null)
                // On its zone colour, as in the climb profile's strip (power, heart rate, grade, W′).
                else -> {
                    val v = cellValue(a, raw(a))
                    GraphicCell(secondaryLabel(a), secondaryText(a, shown(a)), when (if (zoned) cellTint(a, v) else CellTint.NONE) {
                        CellTint.ZONE -> metricZoneColor(context, a, v ?: 0.0, 0.0, cfg.profile, cfg.general.ispalettezwift)
                        CellTint.DESCENT -> descentBlue(v ?: 0.0)
                        CellTint.NONE -> null
                    }, tagRoom = zoned && a.zone in listOf("powerZones", "heartRateZones", "slopeZones", "wprimeZones"))
                }
            }
        })
    }

    internal fun previewFrame(context: Context, nCells: Int): GraphicFrame {
        fun zone(text: String, unit: String, n: Int, zone: Int) =
            GraphicMain(text, unit, listOf(ZoneGauge(zones.getValue(n).map { graphicZoneColor(context, it) }, (zone + 0.5f) / n, "Z${zone + 1}")))
        fun cells(vararg c: Pair<KarooAction, String>) = c.take(nCells).map { (a, t) -> GraphicCell(secondaryLabel(a), t, null) }
        val power = zone("245", "W", 7, 3)
        val hr = zone("152", "bpm", 5, 2)
        val speed = GraphicMain("32.4", "km/h", listOf(ZoneGauge(SPEED_BANDS, speedBandMarker(32.4, 30.3), "+2.1")))
        return when (kind) {
            Kind.POWER -> GraphicFrame(listOf(power.copy(gauges = power.gauges + wPrime(context, 62.0))),
                cells(KarooAction.POWER30s to "238", KarooAction.POWER_NORMALIZED to "231", KarooAction.COUPLING to "+3%"))
            Kind.HR -> GraphicFrame(listOf(hr), cells(KarooAction.AVERAGE_HR to "148", KarooAction.HRPERCENT to "82", KarooAction.COUPLING to "+3%"))
            Kind.POWER_HR -> GraphicFrame(listOf(power, hr),
                cells(KarooAction.POWER_NORMALIZED to "231", KarooAction.HRPERCENT to "82", KarooAction.COUPLING to "+3%"))
            Kind.SPEED -> GraphicFrame(listOf(speed), cells(KarooAction.AVERAGE_SPEED to "30.3", KarooAction.MAX_SPEED to "58.7", KarooAction.SPEED_LAP to "31.2"))
            Kind.SPEED_DISTANCE -> GraphicFrame(listOf(speed, GraphicMain("48.6", "km", listOf(ProgressGauge(0.62f, "62%")))),
                cells(KarooAction.AVERAGE_SPEED to "30.3", KarooAction.DISTANCE_REMAIN to "29.8", KarooAction.TIMETODEST to "1:36"))
            Kind.GEARS -> Gear(2, 2, 50).let { f -> Gear(8, 12, 17).let { r -> GraphicFrame(
                listOf(GraphicMain(gearText(f, r), "", listOf(GearsGauge(f, r)))),
                cells(KarooAction.GEAR_RATIO to "2.94", KarooAction.CADENCE to "88", KarooAction.GEAR_BATTERY to "GOOD")) } }
        }
    }

    private suspend fun compose(context: Context, renderer: GraphicRenderer, frame: GraphicFrame, w: Int, h: Int): RemoteViews {
        val bitmaps = renderer.render(frame, w, h)
        return withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) { PaintedField(bitmaps, frame.mains.joinToString { "${it.text} ${it.unit}" }) }.remoteViews
        }
    }
}
