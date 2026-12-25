package com.enderthor.kCustomField.manager

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.enderthor.kCustomField.BuildConfig
import com.enderthor.kCustomField.FileLogTree
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.extensions.dataStore
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamRideState
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.RideState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

private val installIdKey = stringPreferencesKey("installid")

/** Random tag of this install, so its logs can be grouped without personal data. */
suspend fun Context.installId(): String {
    dataStore.data.first()[installIdKey]?.let { return it }
    val prefs = dataStore.edit { if (it[installIdKey] == null) it[installIdKey] = UUID.randomUUID().toString().take(8) }
    return prefs[installIdKey] ?: "anon"
}

/** Sends the new part of the diagnostic log every few minutes during a ride, and the rest when it ends. */
class LogUploader(private val karooSystem: KarooSystemService, private val context: Context) {
    private val sent = HashMap<String, Long>() // file -> bytes delivered; touched only by the collector
    private var piece = 0

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run() {
        if (!LogReporter.configured) return
        var hadRide = false
        context.streamGeneralSettings().map { it.isfilelogging && it.islogupload }.distinctUntilChanged()
            // null = off: also stops a send under way.
            .flatMapLatest { on -> if (on) karooSystem.streamRideState().map<RideState, Boolean?> { it !is RideState.Idle } else flowOf(null) }
            .distinctUntilChanged()
            .retryWhen { e, _ -> if (e is CancellationException) false else { delay(RETRY_MS); true } }
            .collectLatest { riding ->
                when (riding) {
                    null -> hadRide = false
                    true -> {
                        hadRide = true
                        while (true) { delay(EVERY_MS); drain(PIECES_PER_TURN) }
                    }
                    false -> if (hadRide) {
                        hadRide = false
                        for (i in 1..3) { if (drain(Int.MAX_VALUE)) break; delay(RETRY_MS) }
                    }
                }
            }
    }

    /** True when everything written so far has been delivered. */
    private suspend fun drain(maxPieces: Int): Boolean = try {
        sendPending(maxPieces)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        FileLogTree.write("UPLOAD failed: $e")
        false
    }

    private suspend fun sendPending(maxPieces: Int): Boolean {
        FileLogTree.flush()
        val pending = FileLogTree.sessionFiles().filter { it.length() > (sent[it.name] ?: 0L) }
        if (pending.isEmpty()) return true
        if (!LogReporter.isReachable(karooSystem)) return false
        val id = context.installId()
        var left = maxPieces
        for (f in pending) while (left-- > 0) {
            val from = sent[f.name] ?: 0L
            val bytes = readPiece(f, from) ?: break
            val error = LogReporter.send(String(bytes, Charsets.UTF_8), pieceName(id, f, piece), caption("KDouble log", id), karooSystem)
            if (error != null) { FileLogTree.write("UPLOAD failed: $error"); return false }
            sent[f.name] = from + bytes.size
            piece++
        }
        return left >= 0
    }

    private companion object {
        const val EVERY_MS = 5 * 60_000L
        const val RETRY_MS = 60_000L
        const val PIECES_PER_TURN = 6
    }
}

/**
 * "Send the log now" from the settings: the files of the last day with a log, whatever was already sent. Own
 * scope and connection, so leaving the screen does not cut it.
 */
object ManualLogSend {
    val sending = MutableStateFlow(false)
    val status = MutableStateFlow<String?>(null)

    fun start(app: Context) {
        if (!sending.compareAndSet(expect = false, update = true)) return
        status.value = null
        CoroutineScope(Dispatchers.IO).launch {
            val karoo = KarooSystemService(app)
            try {
                val connected = CompletableDeferred<Unit>()
                karoo.connect { if (it) connected.complete(Unit) }
                status.value = if (withTimeoutOrNull(10_000) { connected.await() } == null) app.getString(R.string.send_log_failed, "Karoo")
                else send(app, karoo)
            } catch (e: Exception) {
                status.value = app.getString(R.string.send_log_failed, e.javaClass.simpleName)
            } finally {
                runCatching { karoo.disconnect() }
                sending.value = false
            }
        }
    }

    private suspend fun send(app: Context, karoo: KarooSystemService): String {
        FileLogTree.flush()
        val files = FileLogTree.recentFiles(app)
        if (files.isEmpty()) return app.getString(R.string.send_log_none)
        val id = app.installId()
        val total = files.sumOf { it.length() }.coerceAtLeast(1)
        var done = 0L
        for (f in files) {
            var from = 0L
            var n = 0
            while (true) {
                val bytes = readPiece(f, from) ?: break
                status.value = app.getString(R.string.send_log_progress, (done * 100 / total).toInt().coerceAtMost(99))
                val text = String(bytes, Charsets.UTF_8)
                val name = pieceName(id, f, n++)
                var error = LogReporter.send(text, name, caption("KDouble manual log", id), karoo)
                if (error != null) { delay(5_000); error = LogReporter.send(text, name, caption("KDouble manual log", id), karoo) }
                if (error != null) return app.getString(R.string.send_log_failed, error)
                from += bytes.size; done += bytes.size
            }
        }
        return app.getString(R.string.send_log_done)
    }
}

private fun pieceName(id: String, f: File, n: Int) = "${f.nameWithoutExtension}_${id}_p${"%03d".format(java.util.Locale.US, n)}.log"

private fun caption(title: String, id: String) = "$title\nAnon tag: $id\nv${BuildConfig.VERSION_NAME} | ${Build.MODEL}"

/** Whole lines from [from], at most one POST's worth; null at the end of the file or if the log rotation deleted it. Throws if it cannot be read. */
internal fun readPiece(f: File, from: Long): ByteArray? = try {
    RandomAccessFile(f, "r").use { raf ->
        val n = minOf(LogReporter.CHUNK_BYTES.toLong(), raf.length() - from).toInt()
        if (n <= 0) return null
        val buf = ByteArray(n)
        raf.seek(from)
        raf.readFully(buf)
        buf.copyOf(LogReporter.cut(buf, n))
    }
} catch (e: IOException) {
    if (f.exists()) throw e else null
}
