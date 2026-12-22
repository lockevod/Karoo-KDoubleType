package com.enderthor.kCustomField.manager

import com.enderthor.kCustomField.BuildConfig
import com.enderthor.kCustomField.extensions.httpRequest
import io.hammerhead.karooext.KarooSystemService
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.cancellation.CancellationException

/**
 * Sends pieces of the diagnostic log to the developer, as KPower/KGhost/KSafe do: through a write-only relay
 * that holds the Telegram token, so the APK carries only its URL (`calib.relay_url` in local.properties;
 * without it nothing is ever sent). Everything goes through [redact] first.
 */
object LogReporter {
    /** Raw bytes per POST: even incompressible, the gzipped body stays under the ~80 KB the Karoo's httpRequest admits. */
    const val CHUNK_BYTES = 60_000
    private const val APP_ID = "kdouble" // must be in the relay's ALLOWED_APPS
    private const val TIMEOUT_MS = 60_000L
    private const val PROBE_TIMEOUT_MS = 8_000L

    val configured: Boolean get() = BuildConfig.LOG_RELAY_URL.startsWith("https://")

    // The log never writes positions (Diag); this covers exception texts, which can quote Karoo events
    // (navigation: route name, polylines, coordinates) or file paths.
    private val JSON_INPUT = Regex("JSON input:.*")
    private val COORD = Regex("(?i)\\b(lat|lng|lon|latitude|longitude)([\"\\s]*[=:]\\s*)-?\\d+([.,]\\d+)?")
    private val NAMED = Regex("(?i)\\b(name|\\w*polyline)([\"\\s]*[=:]\\s*).*")
    // The SDK's own text of a navigation state: the route name comes unlabelled.
    private val NAVIGATING = Regex("Navigating\\w*\\(.*")
    // The SDK quotes the whole raw event (route, rider profile) when it cannot decode one.
    private val RAW_EVENT = Regex("onNext got \\[.*")
    private val PATH = Regex("content://\\S+|/(storage|sdcard|data|mnt)/\\S+")

    fun redact(text: String): String = text
        .replace(JSON_INPUT, "JSON input: •")
        .replace(RAW_EVENT, "onNext got [•]")
        .replace(NAVIGATING, "Navigating(•)")
        .replace(COORD, "$1$2•")
        .replace(NAMED, "$1$2•")
        .replace(PATH, "•")

    /** Where to cut the first [n] bytes of [buf]: after the last line break, or all of it if there is none. */
    fun cut(buf: ByteArray, n: Int): Int {
        for (i in n - 1 downTo 0) if (buf[i] == '\n'.code.toByte()) return i + 1
        return n
    }

    /** Any answer, even an error, means there is a connection; saves pushing a whole piece into a dead link. */
    suspend fun isReachable(karooSystem: KarooSystemService): Boolean = try {
        (withTimeoutOrNull(PROBE_TIMEOUT_MS) { karooSystem.httpRequest("GET", BuildConfig.LOG_RELAY_URL) }?.statusCode ?: 0) > 0
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Null when delivered, else the reason. */
    suspend fun send(text: String, fileName: String, caption: String, karooSystem: KarooSystemService): String? = try {
        val boundary = "KDoubleBoundary_${System.currentTimeMillis()}"
        val body = multipart(boundary, "$fileName.gz", gzip(redact(text)), caption)
        val r = withTimeoutOrNull(TIMEOUT_MS) {
            karooSystem.httpRequest("POST", BuildConfig.LOG_RELAY_URL, mapOf("Content-Type" to "multipart/form-data; boundary=$boundary"), body)
        }
        when {
            r == null -> "timeout"
            r.statusCode in 200..299 && r.body?.toString(Charsets.UTF_8).orEmpty().contains("\"ok\":true") -> null
            else -> "HTTP ${r.statusCode}"
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.javaClass.simpleName
    }

    private fun gzip(text: String): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) } }.toByteArray()

    /** Assembled as bytes: a gzip stream does not survive a String. */
    internal fun multipart(boundary: String, fileName: String, file: ByteArray, caption: String): ByteArray {
        fun field(name: String, value: String) = "--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n"
        val head = field("app", APP_ID) + field("caption", caption) +
            "--$boundary\r\nContent-Disposition: form-data; name=\"document\"; filename=\"$fileName\"\r\nContent-Type: application/gzip\r\n\r\n"
        return head.toByteArray(Charsets.UTF_8) + file + "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
    }
}
