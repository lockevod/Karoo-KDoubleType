package com.enderthor.kCustomField.datatype

import android.content.Context
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.datatype.coupling.Band
import com.enderthor.kCustomField.datatype.coupling.CouplingHub
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.DisplayState
import com.enderthor.kCustomField.extensions.getZone
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamPowerHrSettings
import com.enderthor.kCustomField.extensions.streamUserProfile
import com.enderthor.kCustomField.extensions.zones
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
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

private data class PowerHrCfg(val settings: PowerHrSettings, val general: GeneralSettings, val profile: UserProfile)

/** Graphical Power / HR field (style A). Coupling is read straight from [CouplingHub], not through getFieldFlow. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class CustomPowerHrType(
    private val karooSystem: KarooSystemService,
    datatype: String,
    val kind: Kind,
) : DataTypeImpl("kcustomfield", datatype), SinkView {

    enum class Kind { POWER, HR }

    private val glance = GlanceRemoteViews()

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) =
        startInto(context, config, EmitterSink(emitter))

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) {
        // Per invocation: the SDK may cancel the previous view after this one started.
        val isCancelled = AtomicBoolean(false)
        val diagKey = Diag.viewKey("POWERHR", kind.ordinal, config.preview)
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
                isCancelled.set(true)
                Diag.fieldStop(diagKey)
                scope.cancel()
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Timber.e(e, "POWERHR cancel error")
            }
        }

        if (!isCancelled.get()) Diag.fieldStart(diagKey, "kind=$kind size=${config.viewSize}")
        try {
            sink.onNext(UpdateGraphicConfig(showHeader = false))
            sink.onNext(ShowCustomStreamState(message = "", color = null))
        } catch (e: Exception) {
            Timber.e(e, "POWERHR graphic config failed")
        }

        val (w, h) = config.viewSize
        val density = context.resources.displayMetrics.density
        val nCells = secondaryCount(h)
        val pacer = ViewPacer()

        if (config.preview) {
            scope.launch {
                try {
                    val view = compose(context, previewFrame(context, nCells), w, h, density)
                    if (!isCancelled.get()) sink.updateView(view)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "POWERHR preview error $dataTypeId")
                }
            }
            return
        }

        val cfgFlow = combine(
            context.streamPowerHrSettings(),
            context.streamGeneralSettings(),
            karooSystem.streamUserProfile(),
        ) { s, g, u -> PowerHrCfg(s, g, u) }.distinctUntilChanged()

        // Only what the coupling cell shows: engine status changes must not re-render.
        val coupling = CouplingHub.snapshot
            .map { CouplingSnapshot.EMPTY.copy(state = it.state, percent = it.percent, band = it.band, ftpWarning = it.ftpWarning) }
            .distinctUntilChanged()

        scope.launch {
            var lastSent: PowerHrFrame? = null
            cfgFlow
                .flatMapLatest { cfg ->
                    val main = mainAction(cfg.settings)
                    val secondaries = secondaryActions(cfg.settings).take(nCells)
                    val showWPrime = kind == Kind.POWER && cfg.settings.power.showWPrime
                    // One subscription per distinct metric (no double W′ integration when it is also a secondary).
                    val actions = (listOf(main) + (if (showWPrime) listOf(KarooAction.WPRIME_BALANCE) else emptyList()) +
                        secondaries.filter { it != KarooAction.COUPLING }).distinct()
                    Diag.fieldConfig(diagKey, actions, "wprime=$showWPrime")
                    // Zone colours change only with the config/profile: resolved here, not per frame.
                    val segments = zones[userZonesOf(cfg).size]?.map { colorOf(context, it, cfg.general.ispalettezwift) } ?: emptyList()
                    val noWind = flowOf(StreamHeadWindData(0.0, 0.0))
                    val flows = actions.map {
                        karooSystem.getFieldFlow(DoubleFieldType(it, false), noWind, cfg.general, context,
                            isCancelledProvider = { isCancelled.get() })
                    }
                    combine(combine(flows) { it.toList() }, coupling) { states, snap ->
                        val values = actions.zip(states).associate { (a, s) -> a to climbRawValue(s, a) }
                        buildFrame(context, cfg, segments, main, secondaries, showWPrime, values, snap)
                    }
                }
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) return@retryWhen false
                    Timber.w(cause, "POWERHR flow error $dataTypeId, retry $attempt")
                    delay(carouselRetryDelayMs(attempt))
                    true
                }
                .distinctUntilChanged()
                .onEach { Diag.input(diagKey) }
                .conflate()
                .catch { e -> Timber.e(e, "POWERHR flow stopped $dataTypeId") }
                .collect { frame ->
                    try {
                        pacer.awaitSlot()
                        if (isCancelled.get() || frame == lastSent) return@collect
                        Diag.renderStart(diagKey)
                        val view = compose(context, frame, w, h, density)
                        if (isCancelled.get()) return@collect
                        sink.updateView(view)
                        pacer.mark()
                        lastSent = frame
                        Diag.rendered(diagKey)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "POWERHR render error $dataTypeId") // keep the last frame
                    }
                }
        }
    }

    private fun mainAction(s: PowerHrSettings): KarooAction =
        if (kind == Kind.HR) KarooAction.HR
        else KarooAction.entries.firstOrNull { it.name == s.power.main } ?: KarooAction.POWER3s

    private fun secondaryActions(s: PowerHrSettings): List<KarooAction> =
        (if (kind == Kind.POWER) s.power.secondaries else s.hr.secondaries)
            .mapNotNull { n -> KarooAction.entries.firstOrNull { it.name == n } }

    /** Official Karoo zone colours (as in every KDouble field), or the Zwift palette when chosen. */
    private fun colorOf(context: Context, zone: com.enderthor.kCustomField.extensions.Zone, zwift: Boolean): Int =
        if (zwift) ContextCompat.getColor(context, zone.colorZwift) else com.enderthor.kCustomField.extensions.graphicZoneColor(context, zone)

    private fun userZonesOf(cfg: PowerHrCfg) = if (kind == Kind.POWER) cfg.profile.powerZones else cfg.profile.heartRateZones

    private fun buildFrame(
        context: Context, cfg: PowerHrCfg, segments: List<Int>, main: KarooAction, secondaries: List<KarooAction>,
        showWPrime: Boolean, values: Map<KarooAction, Double?>, snap: CouplingSnapshot,
    ): PowerHrFrame {
        val zwift = cfg.general.ispalettezwift
        val userZones = userZonesOf(cfg)
        val value = values[main]
        val zi = value?.let { zoneIndexOf(it, userZones) }?.takeIf { it < segments.size }
        val wp = if (showWPrime) values[KarooAction.WPRIME_BALANCE] else null
        val wpColor = wp?.let { ContextCompat.getColor(context, wprimeBatteryColor(it)) } ?: COUPLING_RETAINED_COLOR
        return PowerHrFrame(
            main = value?.roundToInt()?.toString() ?: "--",
            unit = if (kind == Kind.POWER) "W" else "bpm",
            zoneLabel = zi?.let { "Z${it + 1}" },
            zoneColor = zi?.let { segments[it] },
            segments = segments,
            marker = if (segments.isEmpty()) null else markerFraction(value, userZones),
            showWPrime = showWPrime,
            wprime = wp?.roundToInt(),
            wprimeColor = wpColor,
            cells = secondaries.map { a ->
                if (a == KarooAction.COUPLING) PowerHrCell(couplingLabel(snap), couplingText(snap), couplingColor(snap))
                else PowerHrCell(secondaryLabel(a), secondaryText(a, values[a]), null)
            },
        )
    }

    private fun previewFrame(context: Context, nCells: Int): PowerHrFrame {
        val power = kind == Kind.POWER
        val n = if (power) 7 else 5
        val zone = if (power) 3 else 2
        val segments = zones.getValue(n).map { colorOf(context, it, false) }
        val snap = CouplingSnapshot.EMPTY.copy(state = DisplayState.CURRENT_PERSONAL, percent = 3, band = Band.NORMAL)
        val coupling = PowerHrCell(KarooAction.COUPLING.label, couplingText(snap), null)
        val cells = if (power) listOf(PowerHrCell("30s", "238", null), PowerHrCell("NP", "231", null), coupling)
        else listOf(PowerHrCell("Avg", "148", null), PowerHrCell("%max", "82", null), coupling)
        return PowerHrFrame(
            main = if (power) "245" else "152",
            unit = if (power) "W" else "bpm",
            zoneLabel = "Z${zone + 1}",
            zoneColor = segments[zone],
            segments = segments,
            marker = (zone + 0.5f) / n,
            showWPrime = power,
            wprime = if (power) 62 else null,
            wprimeColor = ContextCompat.getColor(context, wprimeBatteryColor(62.0)),
            cells = cells.take(nCells),
        )
    }

    private suspend fun compose(context: Context, frame: PowerHrFrame, w: Int, h: Int, density: Float): RemoteViews =
        withContext(Dispatchers.Main) {
            glance.compose(context, DpSize.Unspecified) { PowerHrContent(frame, w, h, density) }.remoteViews
        }
}
