package com.enderthor.kCustomField.datatype.coupling

import android.os.SystemClock
import com.enderthor.kCustomField.extensions.streamActiveRideProfile
import com.enderthor.kCustomField.extensions.streamDataFlow
import com.enderthor.kCustomField.extensions.streamRideState
import com.enderthor.kCustomField.extensions.streamUserProfile
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

const val RESET_INDOOR_MARKER = "reset-indoor"
const val RESET_OUTDOOR_MARKER = "reset-outdoor"

fun rideKindOf(s: RideState): RideKind = when (s) {
    is RideState.Idle -> RideKind.IDLE
    is RideState.Recording -> RideKind.RECORDING
    is RideState.Paused -> RideKind.PAUSED
}

/** Applies and deletes every reset marker in [dir] (written by the config UI); [reset] gets `indoor`. */
fun consumeResetMarkers(dir: File, reset: (Boolean) -> Unit) {
    for ((name, indoor) in listOf(RESET_INDOOR_MARKER to true, RESET_OUTDOOR_MARKER to false)) {
        val marker = File(dir, name)
        if (!marker.exists()) continue
        reset(indoor)
        marker.delete()
    }
}

/** 1 s doubling to 30 s. */
internal fun couplingRetryDelayMs(attempt: Long): Long = (1000L shl attempt.coerceIn(0L, 5L).toInt()).coerceAtMost(30_000L)

private fun <T> Flow<T>.retrying(what: String): Flow<T> = retryWhen { cause, attempt ->
    if (cause is CancellationException) return@retryWhen false
    Timber.w("COUPLING $what stream ended ($cause), retry $attempt")
    delay(couplingRetryDelayMs(attempt))
    true
}.catch { e -> Timber.e(e, "COUPLING $what stream stopped") }

/**
 * Runs the [CouplingEngine] in the extension service (spec v11 §6.1). Every engine call runs on one
 * serialized IO dispatcher (store I/O happens inside engine calls), and every call is followed by a
 * publish to [CouplingHub] and a retain-timer check.
 */
class CouplingRunner(private val karoo: KarooSystemService, filesDir: File) {
    private val dir = File(filesDir, "coupling")

    @OptIn(ExperimentalCoroutinesApi::class)
    private val loop = Dispatchers.IO.limitedParallelism(1)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope) {
        scope.launch(loop) {
            val engine: CouplingEngine
            val store: CouplingStore
            try {
                dir.mkdirs()
                store = CouplingStore(dir, Json)
                engine = CouplingEngine(store, System::currentTimeMillis) { UUID.randomUUID().toString() }
            } catch (e: Exception) {
                Timber.e(e, "COUPLING engine not started")
                return@launch
            }
            val kind = MutableStateFlow<RideKind?>(null)
            var retainAt: Long? = null
            var retainJob: Job? = null

            // Only ever called on `loop` and never suspends, so engine calls cannot interleave.
            fun call(block: () -> Unit) {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "COUPLING engine call failed")
                }
                CouplingHub.publish(engine.snapshot)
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
                                store.resetType(indoor)
                                engine.onHistoryReset()
                            }
                        }
                        if (k == RideKind.IDLE) armed = true
                        engine.onRideState(k, now())
                    }
                    kind.value = k
                }
            }
            launch {
                kind.map { it == RideKind.RECORDING || it == RideKind.PAUSED }.distinctUntilChanged()
                    .flatMapLatest { active ->
                        if (!active) emptyFlow()
                        else merge(
                            raw(DataType.Type.POWER).map { w -> call { engine.onPower(w, now()) } },
                            raw(DataType.Type.HEART_RATE).map { bpm -> call { engine.onHr(bpm, now()) } },
                        )
                    }
                    .collect {}
            }
            launch {
                kind.collectLatest { k ->
                    // shortcut: a plain 1 s delay, not aligned to the engine grid; advanceTo runs every due tick itself.
                    while (k == RideKind.RECORDING) {
                        delay(1000)
                        call { engine.advanceTo(now()) }
                    }
                }
            }
        }
    }

    private fun raw(type: String): Flow<Double?> =
        karoo.streamDataFlow(type).map { (it as? StreamState.Streaming)?.dataPoint?.singleValue }.retrying(type)

    private fun now() = SystemClock.elapsedRealtime()
}
