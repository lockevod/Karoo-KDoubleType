package com.enderthor.kCustomField.datatype.coupling

import android.content.Context
import android.os.SystemClock
import com.enderthor.kCustomField.datatype.KarooAction
import com.enderthor.kCustomField.datatype.calculateWPrimeBalance
import com.enderthor.kCustomField.extensions.streamActiveRideProfile
import com.enderthor.kCustomField.extensions.streamCarouselSettings
import com.enderthor.kCustomField.extensions.streamClimbFieldSettings
import com.enderthor.kCustomField.extensions.streamClimbProfileSettings
import com.enderthor.kCustomField.extensions.streamDoubleFieldSettings
import com.enderthor.kCustomField.extensions.streamOneFieldSettings
import com.enderthor.kCustomField.extensions.streamPowerHrSettings
import com.enderthor.kCustomField.extensions.streamSextupleFieldSettings
import com.enderthor.kCustomField.extensions.streamTripleFieldSettings
import com.enderthor.kCustomField.extensions.streamWPrimeBalanceSettings
import com.enderthor.kCustomField.extensions.streamDataFlow
import com.enderthor.kCustomField.extensions.streamRideState
import com.enderthor.kCustomField.extensions.streamUserProfile
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.datatype.Quintuple
import com.enderthor.kCustomField.datatype.STREAM_TIMEOUT
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.timeout
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

const val COUPLING_DIR = "coupling"
private const val NOT_NEEDED_MS = 10_000L
const val RESET_INDOOR_MARKER = "reset-indoor"
const val RESET_OUTDOOR_MARKER = "reset-outdoor"

fun rideKindOf(s: RideState): RideKind = when (s) {
    is RideState.Idle -> RideKind.IDLE
    is RideState.Recording -> RideKind.RECORDING
    is RideState.Paused -> RideKind.PAUSED
}

/** Applies every reset marker in [dir] (written by the config UI); [reset] gets `indoor`, a marker is deleted only when it returns true. */
fun consumeResetMarkers(dir: File, reset: (Boolean) -> Boolean) {
    for ((name, indoor) in listOf(RESET_INDOOR_MARKER to true, RESET_OUTDOOR_MARKER to false)) {
        val marker = File(dir, name)
        if (!marker.exists()) continue
        if (reset(indoor)) marker.delete()
    }
}

/**
 * Resubscribe delay. A silent stream (timeout) comes back after 1 s for the first 3 timeouts, because a
 * 30 s gap would reset the engine's filter; after that (a missing sensor) 2, 4 .. 60 s. Errors back off
 * 1, 2, 4 .. 30 s. A data emission clears both counts.
 */
internal class RetryBackoff {
    private var errors = 0
    private var timeouts = 0

    fun onEmit() { errors = 0; timeouts = 0 }

    fun nextDelayMs(timedOut: Boolean): Long =
        if (timedOut) (1000L shl (timeouts++ - 2).coerceIn(0, 6)).coerceAtMost(60_000L)
        else (1000L shl errors.coerceAtMost(5)).coerceAtMost(30_000L).also { errors++ }
}

/** Power meters go Idle while coasting: connected, so a long descent must not back off and miss the first watts after it. */
internal fun sensorAlive(s: StreamState): Boolean =
    s is StreamState.Idle || (s as? StreamState.Streaming)?.dataPoint?.singleValue != null

/**
 * Retry with [RetryBackoff]; with [timeoutMs], a stream silent that long is resubscribed (and re-seeded).
 * Only emissions for which [isData] holds reset the backoff (a missing sensor re-seeds "no value").
 */
@OptIn(FlowPreview::class)
internal fun <T> Flow<T>.retrying(what: String, timeoutMs: Long? = null, tag: String = "COUPLING", isData: (T) -> Boolean = { true }): Flow<T> {
    val backoff = RetryBackoff()
    val source = if (timeoutMs == null) this else timeout(timeoutMs.milliseconds)
    return source.onEach { if (isData(it)) backoff.onEmit() }.retryWhen { cause, attempt ->
        val timedOut = cause is TimeoutCancellationException
        if (!timedOut && cause is CancellationException) return@retryWhen false
        if (!timedOut) Timber.w("$tag $what stream ended ($cause), retry $attempt")
        delay(backoff.nextDelayMs(timedOut))
        true
    }.catch { e -> Timber.e(e, "$tag $what stream stopped") }
}

/**
 * One store and one serialized loop per process: a service recreated while the process lives must not run a
 * second writer on the same files (lost writes, interleaved `.tmp`). The settings UI keeps its own read-only store.
 */
internal object CouplingProcess {
    @OptIn(ExperimentalCoroutinesApi::class)
    val loop = Dispatchers.IO.limitedParallelism(1)
    /** Only touched on [loop]. */
    var store: CouplingStore? = null
    var job: Job? = null

    /** The shared store, rebuilt when its load failed (inactive) so a new runner retries, as a new service did. */
    fun storeFor(create: () -> CouplingStore): CouplingStore =
        store?.takeUnless { it.inactive } ?: create().also { store = it }
}

/**
 * Runs the [CouplingEngine] in the extension service (spec v11 §6.1). Every engine call runs on one
 * serialized IO dispatcher (store I/O happens inside engine calls), and every call is followed by a
 * publish to [CouplingHub] and a retain-timer check.
 */
class CouplingRunner(private val karoo: KarooSystemService, private val context: Context) {
    private val dir = File(context.filesDir, COUPLING_DIR)

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    fun start(scope: CoroutineScope): Unit = synchronized(CouplingProcess) {
        val previous = CouplingProcess.job
        CouplingProcess.job = scope.launch(CouplingProcess.loop) {
            previous?.cancelAndJoin() // the old engine stops before this one touches the store
            val engine: CouplingEngine
            val store: CouplingStore
            try {
                dir.mkdirs()
                store = CouplingProcess.storeFor { CouplingStore(dir, Json) }
                store.forgetOpenSession()
                engine = CouplingEngine(store, System::currentTimeMillis, { UUID.randomUUID().toString() }, needed = false)
            } catch (e: Exception) {
                Timber.e(e, "COUPLING engine not started")
                return@launch
            }
            val kind = MutableStateFlow<RideKind?>(null)
            // Whether the active ride profile shows Coupling: power/HR, the ticker and checkpoints only then.
            val needed = MutableStateFlow(false)
            val profileIds = MutableStateFlow<List<String>?>(null)
            // A session is open (both sensors have delivered): the 1 s ticker runs only then.
            val open = MutableStateFlow(false)
            var retainAt: Long? = null
            var retainJob: Job? = null
            var failureLogged = false // one stack trace per ride, not one per tick

            // Only ever called on `loop` and never suspends, so engine calls cannot interleave.
            fun call(block: () -> Unit) {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!failureLogged) Timber.e(e, "COUPLING engine call failed")
                    failureLogged = true
                }
                CouplingHub.publish(engine.snapshot)
                if (engine.sessionOpen != open.value) {
                    open.value = engine.sessionOpen
                    Diag.coupling(if (open.value) "session open" else "session closed")
                }
                val expiry = engine.retainExpiryMono()
                if (expiry == retainAt) return
                retainAt = expiry
                retainJob?.cancel()
                retainJob = expiry?.let { at ->
                    launch {
                        delay((at - now()).coerceAtLeast(0L))
                        retainAt = null // force a reschedule if the engine still holds a (later) expiry
                        call { engine.onRetainTimer(now()) }
                    }
                }
            }

            call { engine.onStart(now()) }

            launch {
                karoo.streamUserProfile().retrying("profile").collect { p ->
                    call { engine.onProfile(EngineProfile(p.ftp, p.maxHr, p.restingHr, p.heartRateZones.map { it.max })) }
                }
            }
            launch {
                karoo.streamActiveRideProfile().retrying("ride profile").collect { a ->
                    call { engine.onRideProfile(a.profile.id, a.profile.indoor) }
                    profileIds.value = a.profile.pages.flatMap { p -> p.elements.map { it.dataTypeId } }
                }
            }
            launch { keepWPrime(profileIds.filterNotNull(), kind) }
            launch {
                combine(profileIds.filterNotNull(), fieldSettings().retrying("settings")) { ids, s -> couplingNeeded(ids, s) }
                    .distinctUntilChanged()
                    // The ride app lists another profile for a few seconds when it rebuilds its fields (a stop of
                    // a minute did it on a real ride): closing the session then costs a whole new warm-up.
                    .debounce { if (it) 0L else NOT_NEEDED_MS }
                    .distinctUntilChanged()
                    .collect { n ->
                        Diag.coupling("needed=$n")
                        call { engine.onNeeded(n, now()) }
                        needed.value = n
                    }
            }
            launch {
                // Reset markers apply once per ride: at the first RECORDING after start or after IDLE.
                var armed = true
                karoo.streamRideState().retrying("ride state").collect { rs ->
                    val k = rideKindOf(rs)
                    call {
                        if (k == RideKind.RECORDING && armed) {
                            armed = false
                            consumeResetMarkers(dir) { indoor ->
                                Timber.i("COUPLING reset ${if (indoor) "indoor" else "outdoor"} history")
                                store.resetType(indoor).also { if (it) engine.onHistoryReset() }
                            }
                        }
                        if (k == RideKind.IDLE) { armed = true; failureLogged = false }
                        engine.onRideState(k, now())
                    }
                    kind.value = k
                }
            }
            launch {
                combine(kind, needed) { k, n -> n && (k == RideKind.RECORDING || k == RideKind.PAUSED) }.distinctUntilChanged()
                    .flatMapLatest { active ->
                        if (!active) emptyFlow()
                        else merge(
                            states(DataType.Type.POWER).map { s -> call { engine.onPower(s.single(), now(), s is StreamState.Idle) } },
                            raw(DataType.Type.HEART_RATE).map { bpm -> call { engine.onHr(bpm, now()) } },
                        )
                    }
                    .collect {}
            }
            launch {
                combine(kind, open) { k, o -> o && k == RideKind.RECORDING }.distinctUntilChanged().collectLatest { run ->
                    // shortcut: a plain 1 s delay, not aligned to the engine grid; advanceTo runs every due tick itself.
                    while (run) {
                        delay(1000)
                        call { engine.advanceTo(now()) }
                    }
                }
            }
        }
    }

    /** Every field setting that can show Coupling, read through the DataStore stream functions. */
    /**
     * W′ balance is integrated by whoever shows it, at most 5 s per step: with its view hidden (carousel, another
     * page) the effort meanwhile was lost. This keeps it going during the ride while the profile shows it anywhere.
     */
    private suspend fun keepWPrime(profileIds: Flow<List<String>>, kind: Flow<RideKind?>) {
        combine(profileIds, fieldSettings().retrying("settings"), kind) { ids, s, k ->
            (k == RideKind.RECORDING || k == RideKind.PAUSED) && metricNeeded(ids, s, KarooAction.WPRIME_BALANCE)
        }.distinctUntilChanged().flatMapLatest { on ->
            if (!on) emptyFlow()
            else combine(raw(DataType.Type.POWER), karoo.streamUserProfile(), context.streamWPrimeBalanceSettings()) { w, p, s ->
                if (w != null) calculateWPrimeBalance(w, p, s)
            }.retrying("W′")
        }.collect {}
    }

    private fun fieldSettings(): Flow<CouplingFieldSettings> = combine(
        combine(
            context.streamDoubleFieldSettings(), context.streamSextupleFieldSettings(), context.streamTripleFieldSettings(),
            context.streamOneFieldSettings(), context.streamClimbFieldSettings(), ::Quintuple,
        ),
        combine(context.streamClimbProfileSettings(), context.streamPowerHrSettings(), context.streamCarouselSettings(), ::Triple),
    ) { q, t -> CouplingFieldSettings(q.first, q.second, q.third, q.fourth, q.fifth, t.first, t.second, t.third) }

    private fun states(type: String): Flow<StreamState> =
        karoo.streamDataFlow(type).retrying(type, STREAM_TIMEOUT, isData = ::sensorAlive)

    private fun StreamState.single(): Double? = (this as? StreamState.Streaming)?.dataPoint?.singleValue

    private fun raw(type: String): Flow<Double?> = states(type).map { it.single() }

    private fun now() = SystemClock.elapsedRealtime()
}
