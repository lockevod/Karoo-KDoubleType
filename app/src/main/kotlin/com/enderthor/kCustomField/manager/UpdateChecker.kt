package com.enderthor.kCustomField.manager

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import com.enderthor.kCustomField.BuildConfig
import com.enderthor.kCustomField.FileLogTree
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.dataStore
import com.enderthor.kCustomField.extensions.httpRequest
import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamRideState
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.SystemNotification
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import timber.log.Timber
import kotlin.coroutines.cancellation.CancellationException

/** The fields of the published `app/manifest.json` the notice needs; missing ones decode to "no update". */
@Serializable
data class UpdateManifest(val latestVersionCode: Int = 0, val latestVersion: String = "")

/** Notice of a newer published KDouble, as in KGhost/KSafe: once per start, never during a ride, at most every 3 days. */
object UpdateChecker {
    private const val STARTUP_DELAY_MS = 45_000L
    private const val MAX_TRIES = 4
    private const val RETRY_DELAY_MS = 5 * 60_000L
    private const val HTTP_TIMEOUT_MS = 15_000L
    private const val MIN_DAYS = 3L

    // Not the releases/latest/download URL: it answers 302, which the Karoo's httpRequest treats as a failure.
    private const val MANIFEST_URL = "https://raw.githubusercontent.com/lockevod/Karoo-KDoubleType/main/app/manifest.json"
    private val noticeDayKey = longPreferencesKey("updatenoticeday")

    fun isNewer(latest: Int, current: Int): Boolean = latest > current

    /** Null on a malformed body: "no update". */
    fun parseManifest(raw: String): UpdateManifest? =
        try { jsonWithUnknownKeys.decodeFromString<UpdateManifest>(raw) } catch (e: Exception) { null }

    suspend fun run(context: Context, karooSystem: KarooSystemService) {
        delay(STARTUP_DELAY_MS)
        // Switching it off also drops a check under way or a notice waiting for the ride to end.
        context.streamGeneralSettings().map { it.isupdatecheck }.distinctUntilChanged()
            .catch { e -> Timber.e(e, "UPDATE settings failed") }
            .collectLatest { on -> if (on) checkWithRetries(context, karooSystem) }
    }

    private suspend fun checkWithRetries(context: Context, karooSystem: KarooSystemService) {
        val today = System.currentTimeMillis() / 86_400_000L
        val last = context.dataStore.data.catch { emit(emptyPreferences()) }.first()[noticeDayKey] ?: 0L
        // A last day in the future (clock set back) must not silence the notice.
        if (!BuildConfig.DEBUG && today - last in 0 until MIN_DAYS) return
        repeat(MAX_TRIES) { i ->
            if (i > 0) delay(RETRY_DELAY_MS)
            val done = try {
                check(context, karooSystem, today)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "UPDATE check failed")
                false
            }
            if (done) return
        }
    }

    /** True when finished (up to date, notified, or a permanent error); false to try again. */
    private suspend fun check(context: Context, karooSystem: KarooSystemService, today: Long): Boolean {
        val response = withTimeoutOrNull(HTTP_TIMEOUT_MS) { karooSystem.httpRequest("GET", MANIFEST_URL) }
        FileLogTree.write("UPDATE check http=${response?.statusCode} current=${BuildConfig.VERSION_CODE}")
        // 0: the request never reached the network (no phone or Wi-Fi yet).
        if (response == null || response.statusCode == 0 || response.statusCode >= 500) return false
        if (response.statusCode !in 200..299) return true
        val manifest = parseManifest(response.body?.toString(Charsets.UTF_8).orEmpty()) ?: return true
        if (!isNewer(manifest.latestVersionCode, BuildConfig.VERSION_CODE)) return true
        karooSystem.streamRideState().first { it is RideState.Idle } // the current state arrives at once
        context.dataStore.edit { it[noticeDayKey] = today }
        karooSystem.dispatch(
            SystemNotification(
                id = "kdouble-update-${manifest.latestVersionCode}",
                message = context.getString(R.string.update_available_message, manifest.latestVersion),
                header = context.getString(R.string.update_available_title),
            )
        )
        return true
    }
}
