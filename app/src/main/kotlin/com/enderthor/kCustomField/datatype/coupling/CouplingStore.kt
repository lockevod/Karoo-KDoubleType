package com.enderthor.kCustomField.datatype.coupling

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class TypeData(
    val history: List<RideSummary> = emptyList(),
    val mi: List<Double> = emptyList(),
    val ftp: FtpWarningState = FtpWarningState(),
)

@Serializable
data class CouplingData(
    val schema: Int = 1,
    val indoor: TypeData = TypeData(),
    val outdoor: TypeData = TypeData(),
    val closedSessions: List<String> = emptyList(),
    /** When both model files were found damaged; kept by later writes (see [CouplingStore.corruptionNotice]). */
    val corruptionNoticeAtMs: Long? = null,
)

private const val SCHEMA = 1
private const val KEEP = 10
private const val KEEP_SESSIONS = 50
private const val NOTICE_TTL_MS = 7L * 24 * 3600 * 1000

/**
 * Coupling persistence (spec v11 §6.2): models.json (+ models.bak.json) and checkpoint.json in [dir],
 * every write as `*.tmp` + rename. Access error (IOException) on load: inactive for this process, nothing touched.
 * Corruption: use the backup; if it is bad too, copy both to `*.corrupt-<ms>` and start empty.
 */
class CouplingStore(
    private val dir: File, json: Json, private val readOnly: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
) : CouplingStorePort {
    private val codec = Json(from = json) { ignoreUnknownKeys = true }
    private val models = File(dir, "models.json")
    private val bak = File(dir, "models.bak.json")
    private val checkpointFile = File(dir, "checkpoint.json")

    private sealed interface Read {
        object Missing : Read
        object Corrupt : Read
        class Ok(val data: CouplingData) : Read
    }

    private var data = CouplingData()
    private var inactive = false
    /** models.json on disk is known good, so it may become the backup. */
    private var modelsGood = false
    /** checkpoint.json could not be read (IOException): never touch it in this process. */
    private var checkpointInactive = false
    private class PendingClose(val cp: Checkpoint, val summary: RideSummary?, val warnings: FtpWarningState)

    /** A close failed to write models: its checkpoint must survive and the close is retried on the next mutating call. */
    private var pending: PendingClose? = null

    /** Both files were corrupt when this instance loaded (the service store then persists the fact below). */
    private var corruptSeen = false

    /**
     * True while the persisted notice is younger than 7 days or this load saw corruption. The service store
     * writes the timestamp into models.json, so the read-only settings store still sees it after the boot
     * rewrite; it is cleared by [resetType] (the user re-learns) or by expiry.
     */
    val corruptionNotice: Boolean
        get() = corruptSeen || data.corruptionNoticeAtMs?.let { now() - it in 0 until NOTICE_TTL_MS } == true

    init {
        try { load() } catch (e: IOException) { inactive = true; data = CouplingData() }
    }

    private fun read(f: File): Read {
        if (!f.exists()) return Read.Missing
        val text = f.readText() // IOException propagates: access error
        return try {
            val d = codec.decodeFromString<CouplingData>(text)
            if (d.schema in 1..SCHEMA) Read.Ok(d) else Read.Corrupt
        } catch (e: IllegalArgumentException) { Read.Corrupt } // SerializationException is one
    }

    private fun quarantine(vararg files: File) {
        if (readOnly) return // settings UI: never copy or touch files
        val stamp = System.currentTimeMillis()
        for (f in files) if (f.exists()) f.copyTo(File(dir, "${f.name}.corrupt-$stamp"), overwrite = true)
    }

    private fun markCorrupt() {
        corruptSeen = true
        if (!readOnly) data = CouplingData(corruptionNoticeAtMs = now())
    }

    private fun load() {
        when (val m = read(models)) {
            is Read.Ok -> { data = m.data; modelsGood = true }
            Read.Missing -> when (val b = read(bak)) {
                is Read.Ok -> data = b.data
                Read.Corrupt -> { quarantine(bak); markCorrupt() }
                Read.Missing -> {}
            }
            Read.Corrupt -> when (val b = read(bak)) {
                is Read.Ok -> data = b.data
                else -> { quarantine(models, bak); markCorrupt() }
            }
        }
    }

    private fun typeOf(indoor: Boolean) = if (indoor) data.indoor else data.outdoor

    private fun withType(indoor: Boolean, t: TypeData) = if (indoor) data.copy(indoor = t) else data.copy(outdoor = t)

    private fun atomicWrite(target: File, text: String) {
        dir.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) throw IOException("rename failed: $target")
    }

    /** Persists [next] (backup first); on failure keeps the old in-memory state and returns false. */
    private fun commit(next: CouplingData): Boolean {
        if (inactive) return false
        return try {
            if (modelsGood && models.exists()) atomicWrite(bak, models.readText())
            atomicWrite(models, codec.encodeToString(CouplingData.serializer(), next))
            data = next
            modelsGood = true
            true
        } catch (e: IOException) { false }
    }

    @Synchronized override fun history(indoor: Boolean) = typeOf(indoor).history
    @Synchronized override fun ftpWarnings(indoor: Boolean) = typeOf(indoor).ftp
    @Synchronized override fun bandMi(indoor: Boolean) = typeOf(indoor).mi

    @Synchronized override fun pendingCheckpoint(): Checkpoint? {
        if (inactive || checkpointInactive) return null
        return try {
            if (!checkpointFile.exists()) return null
            val text = checkpointFile.readText()
            try { codec.decodeFromString<Checkpoint>(text) } catch (e: IllegalArgumentException) {
                quarantine(checkpointFile)
                null
            }
        } catch (e: IOException) { checkpointInactive = true; null }
    }

    @Synchronized override fun writeCheckpoint(cp: Checkpoint) {
        if (inactive || checkpointInactive) return
        retryPending()
        if (pending != null) return // checkpoint.json still protects the unsaved close
        try { atomicWrite(checkpointFile, codec.encodeToString(Checkpoint.serializer(), cp)) } catch (e: IOException) { /* retried next checkpoint */ }
    }

    @Synchronized override fun writeFtpWarnings(indoor: Boolean, state: FtpWarningState) {
        retryPending()
        commit(withType(indoor, typeOf(indoor).copy(ftp = state)))
    }

    /** Saves the close into models (idempotent through closedSessions); false when the write failed. */
    private fun applyClose(cp: Checkpoint, summary: RideSummary?, warnings: FtpWarningState): Boolean {
        if (cp.sessionId in data.closedSessions) return true
        val t = typeOf(cp.indoor)
        val nt = t.copy(
            history = if (summary != null) (listOf(summary) + t.history).take(KEEP) else t.history,
            mi = if (summary?.mi != null) (listOf(summary.mi) + t.mi).take(KEEP) else t.mi,
            ftp = warnings,
        )
        return commit(withType(cp.indoor, nt).copy(closedSessions = (data.closedSessions + cp.sessionId).takeLast(KEEP_SESSIONS)))
    }

    private fun retryPending() {
        val p = pending ?: return
        if (inactive || !applyClose(p.cp, p.summary, p.warnings)) return
        pending = null
        if (!checkpointInactive) checkpointFile.delete() // that file belongs to the close just saved
    }

    @Synchronized override fun close(cp: Checkpoint, summary: RideSummary?, warnings: FtpWarningState) {
        if (inactive) return
        retryPending()
        if (!applyClose(cp, summary, warnings)) {
            if (pending == null) pending = PendingClose(cp, summary, warnings)
            return // checkpoint stays
        }
        if (pending != null) return // checkpoint.json belongs to the older unsaved close
        if (!checkpointInactive) checkpointFile.delete()
    }

    /** Empties one ride type; false when it could not be persisted (inactive store or write error). */
    @Synchronized fun resetType(indoor: Boolean): Boolean {
        retryPending()
        return commit(withType(indoor, TypeData()).copy(corruptionNoticeAtMs = null))
    }
}
