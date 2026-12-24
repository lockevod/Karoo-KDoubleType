package com.enderthor.kCustomField.datatype

import android.os.SystemClock
import com.enderthor.kCustomField.Diag
import com.enderthor.kCustomField.datatype.coupling.retrying
import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import com.enderthor.kCustomField.extensions.streamDataFlow
import com.enderthor.kCustomField.extensions.streamRideState
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnNavigationState.NavigationState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** An older position is not used: the Karoo's instead. */
const val GPS_FRESH_MS = 15_000L
private const val SAVE_MS = 30_000L
private const val SAME_RIDE_MS = 12 * 3_600_000L

data class RouteId(val polyline: String, val reversed: Boolean, val distanceM: Double)

fun NavigationState.NavigatingRoute.routeId() = RouteId(routePolyline, reversed, routeDistance)

/** [atMs]: elapsed time of the GPS fix behind it. [joinM]: where the way back the Karoo proposes meets the route. */
data class RoutePosition(
    val route: RouteId, val posM: Double?, val onLine: Boolean, val lost: Boolean, val ridden: List<Pair<Double, Double>>, val atMs: Long,
    val joinM: Double? = null,
) {
    /** What the profile draws as ridden: judged from this same GPS position, or from where the way back leads if that is before. */
    fun drawnRidden(): List<Pair<Double, Double>>? = posM?.let { leftBehind(ridden, minOf(it, joinM ?: it)) }
}

@Serializable
private data class SavedRoute(val route: Int, val atMs: Long, val progress: SavedProgress)

/**
 * Feeds [RouteProgress] with the live streams. One per service, so what was ridden outlives the views (a carousel
 * recreates them); it starts with the first view that needs it and only streams while a route is loaded.
 */
class RouteTracker(
    private val karoo: KarooSystemService,
    private val navigation: StateFlow<NavigationState?>,
    private val scope: CoroutineScope,
    private val file: File,
) {
    private val _position = MutableStateFlow<RoutePosition?>(null)
    /** null = no route or no position from GPS: use the Karoo's own. */
    val position: StateFlow<RoutePosition?> = _position
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        // Every ride starts clean, even on the same route: the distance alone does not tell two rides apart.
        val rides = MutableStateFlow(0)
        scope.launch { karoo.streamRideState().retrying("ride state", tag = "ROUTE").collect { if (it is RideState.Idle) rides.value++ } }
        scope.launch {
            var ride = 0
            var seenLoading = false // the route already there at the start was loaded we do not know when
            var last: Pair<RouteId, RouteProgress>? = null
            combine(navigation.filterNotNull().map { (it as? NavigationState.NavigatingRoute)?.routeId() }, rides) { id, r -> id to r }.distinctUntilChanged()
                .collectLatest { (id, r) ->
                    _position.value = null
                    if (r != ride) { ride = r; last = null; file.delete() }
                    val live = seenLoading
                    seenLoading = true
                    if (id == null) return@collectLatest
                    track(id, last?.takeIf { it.first == id }?.second, live) { last = id to it }
                }
        }
    }

    private suspend fun track(id: RouteId, known: RouteProgress?, loadedNow: Boolean, onCreated: (RouteProgress) -> Unit) {
        val points = decodeRoutePolyline(id.polyline).let { if (id.reversed) it.reversed() else it }
        if (points.size < 2) return
        val path = RoutePath(points, id.distanceM)
        var progress = known
        var odo: Double? = null
        var remaining: Double? = null
        var savedAt = SystemClock.elapsedRealtime()
        var wayBack: String? = null
        var way: WayBack? = null
        merge(
            values(DataType.Type.DISTANCE).map { v -> { odo = v?.get(DataType.Field.DISTANCE) ?: odo } },
            values(DataType.Type.DISTANCE_TO_DESTINATION).map { v -> { remaining = v?.get(DataType.Field.DISTANCE_TO_DESTINATION) } },
            values(DataType.Type.LOCATION).mapNotNull { it }.map { v ->
                fix@{
                    val lat = v[DataType.Field.LOC_LATITUDE] ?: return@fix
                    val lng = v[DataType.Field.LOC_LONGITUDE] ?: return@fix
                    // The Karoo also serves a cached position before the lock, with a poor or no accuracy.
                    if (!lat.isFinite() || !lng.isFinite() || (v[DataType.Field.LOC_ACCURACY] ?: 999.0) > 50.0) return@fix
                    val ridden = odo ?: return@fix
                    val p = progress ?: RouteProgress(path, if (loadedNow) ridden else 0.0, load(id, ridden)).also { progress = it; onCreated(it) }
                    val nav = navigation.value as? NavigationState.NavigatingRoute
                    val rejoining = nav?.rejoinDistance != null
                    if (nav?.rejoinPolyline != wayBack) {
                        wayBack = nav?.rejoinPolyline
                        way = wayBack?.let { WayBack(decodeRoutePolyline(it), path) }
                    }
                    val karooPos = remaining?.takeIf { isTrustedRemaining(rejoining, it) }?.let { (id.distanceM - it).coerceAtLeast(0.0) }
                    val before = p.ridden.size
                    p.onFix(lat, lng, v[DataType.Field.LOC_BEARING], ridden, karooPos)
                    val now = SystemClock.elapsedRealtime()
                    _position.value = RoutePosition(id, p.posM, p.onLine, p.lost, p.ridden, now, way?.joinM(lat, lng, remaining))
                    if (p.ridden.size != before || now - savedAt > SAVE_MS) { savedAt = now; save(id, p) }
                    if (p.ridden.size != before) Diag.climbProfileEvent { "ridden=${p.ridden.map { (a, b) -> "${a.toInt()}-${b.toInt()}" }} odo=${ridden.toInt()} karoo=${karooPos?.toInt()}" }
                }
            },
        ).collect {
            try { it() } catch (e: Exception) { Timber.e(e, "ROUTE position failed") } // plain code: nothing to cancel here
        }
    }

    private fun save(id: RouteId, p: RouteProgress) {
        val progress = p.save() ?: return
        val tmp = File(file.path + ".tmp")
        tmp.writeText(Json.encodeToString(SavedRoute(id.hashCode(), System.currentTimeMillis(), progress)))
        tmp.renameTo(file)
    }

    /** The progress saved by the extension's previous run, if this is still the same ride. */
    private fun load(id: RouteId, odoM: Double): SavedProgress? = runCatching {
        if (!file.exists()) return null
        val s = jsonWithUnknownKeys.decodeFromString<SavedRoute>(file.readText())
        s.progress.takeIf { s.route == id.hashCode() && System.currentTimeMillis() - s.atMs in 0..SAME_RIDE_MS && odoM >= it.lastOdo - 1 }
    }.onFailure { Timber.e(it, "ROUTE saved progress unreadable") }.getOrNull()

    /** Raw values; null = the stream has none. Silent streams are resubscribed: the Karoo drops some without a word. */
    private fun values(type: String) = karoo.streamDataFlow(type)
        .map { (it as? StreamState.Streaming)?.dataPoint?.values }
        .retrying(type, 30_000L, tag = "ROUTE") { it != null }
}
