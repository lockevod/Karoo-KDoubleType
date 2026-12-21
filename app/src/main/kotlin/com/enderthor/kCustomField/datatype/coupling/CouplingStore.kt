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
// Closed session ids (tiny strings): a leftover whose delete kept failing is skipped, not re-applied.
// Residual risk: a file that still cannot be deleted after 200 later sessions would be applied again.
private const val KEEP_SESSIONS = 200
private const val NOTICE_TTL_MS = 7L * 24 * 3600 * 1000

/**
 * Coupling persistence (spec v11 §6.2): models.json (+ models.bak.json) and one `checkpoint-<sessionId>.json`
 * per session in [dir], every write as `*.tmp` + rename. A checkpoint is deleted only after its close is
 * committed to models, so a failed close is retried (any session that is not the open one) on every mutating
 * call; a legacy `checkpoint.json` is one more leftover. Access error (IOException) on load: inactive for this process, nothing touched.
 * Corruption: use the backup; if it is bad too, copy both to `*.corrupt-<ms>` and start empty.
 */
class CouplingStore(
    private val dir: File, json: Json, private val readOnly: Boolean = false,
    private val now: () -> Long = System::currentTimeMillis,
) : CouplingStorePort {
    private val codec = Json(from = json) { ignoreUnknownKeys = true }
    private val models = File(dir, "models.json")
    private val bak = File(dir, "models.bak.json")
    private fun checkpointFile(sessionId: String) = File(dir, "checkpoint-$sessionId.json")

    private sealed interface Read {
        object Missing : Read
        object Corrupt : Read
        class Ok(val data: CouplingData) : Read
    }

    private var data = CouplingData()
    /** Load hit an access error: nothing is read or written in this instance. */
    var inactive = false
        private set
    /** models.json on disk is known good, so it may become the backup. */
    private var modelsGood = false
    /** Session whose checkpoint is being written (the ride in progress): never closed as a leftover. */
    private var openSession: String? = null

    /** Checkpoint files that could not be read (IOException): never touched again in this process. */
    private val unreadable = mutableSetOf<String>()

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

    private fun isCheckpoint(name: String) = name == "checkpoint.json" || (name.startsWith("checkpoint-") && name.endsWith(".json"))

    /** Saved checkpoints of sessions other than the open one, oldest first. Corrupt ones are quarantined. */
    private fun leftovers(): List<Pair<File, Checkpoint>> {
        if (inactive || readOnly) return emptyList()
        val own = openSession?.let { checkpointFile(it).name }
        val files = dir.listFiles { f -> isCheckpoint(f.name) && f.name != own && f.name !in unreadable } ?: return emptyList()
        return files.mapNotNull { f ->
            val text = try { f.readText() } catch (e: IOException) { unreadable += f.name; return@mapNotNull null }
            val cp = try { codec.decodeFromString<Checkpoint>(text) } catch (e: IllegalArgumentException) {
                try { quarantine(f); if (!f.delete()) unreadable += f.name } catch (e: IOException) { unreadable += f.name } // copy failed: leave it
                return@mapNotNull null
            }
            (f to cp).takeIf { cp.sessionId != openSession }
        }.sortedBy { it.second.startEpochMs }
    }

    /** Checkpoints a [closeLeftovers] call would close (tests and diagnostics). */
    @Synchronized fun pendingCheckpoints(): List<Checkpoint> = leftovers().map { it.second }

    /** Applies leftovers oldest first; stops at the first failed write so the order of FTP evidence holds. */
    private fun retryLeftovers(extra: Checkpoint? = null) {
        if (inactive || readOnly) return
        val found = leftovers()
        // The final state supersedes that session's older periodic file; the file goes only after it commits.
        val all: List<Pair<File?, Checkpoint>> = if (extra == null) found else
            found.filter { it.second.sessionId != extra.sessionId } +
                (found.firstOrNull { it.second.sessionId == extra.sessionId }?.first to extra)
        for ((file, cp) in all.sortedBy { it.second.startEpochMs }) {
            if (!applyClose(cp)) return
            if (file != null && !file.delete()) unreadable += file.name // closed already: do not re-read it every sweep
        }
    }

    @Synchronized override fun closeLeftovers() = retryLeftovers()

    private fun saveCheckpoint(cp: Checkpoint): Boolean = try {
        atomicWrite(checkpointFile(cp.sessionId), codec.encodeToString(Checkpoint.serializer(), cp))
        true
    } catch (e: IOException) { false }

    @Synchronized override fun writeCheckpoint(cp: Checkpoint) {
        if (inactive) return
        openSession = cp.sessionId
        retryLeftovers()
        saveCheckpoint(cp) // on failure the previous one stays; retried at the next checkpoint
    }

    /** A new runner took over (service recreated): the previous runner's open session becomes a leftover. */
    @Synchronized fun forgetOpenSession() { openSession = null }

    @Synchronized override fun writeFtpWarnings(indoor: Boolean, state: FtpWarningState) {
        retryLeftovers()
        commit(withType(indoor, typeOf(indoor).copy(ftp = state)))
    }

    /** Saves the close into models (idempotent through closedSessions); false when the write failed. */
    private fun applyClose(cp: Checkpoint): Boolean {
        if (cp.sessionId in data.closedSessions) return true
        val summary = rideSummaryOf(cp)
        val t = typeOf(cp.indoor)
        val nt = t.copy(
            history = if (summary != null) (listOf(summary) + t.history).take(KEEP) else t.history,
            mi = if (summary?.mi != null) (listOf(summary.mi) + t.mi).take(KEEP) else t.mi,
            ftp = t.ftp.withRide(cp), // from the stored state: applying sessions in any order keeps all evidence
        )
        return commit(withType(cp.indoor, nt).copy(closedSessions = (data.closedSessions + cp.sessionId).takeLast(KEEP_SESSIONS)))
    }

    @Synchronized override fun close(cp: Checkpoint) {
        if (inactive) return
        if (openSession == cp.sessionId) openSession = null
        // The final state goes to its own file first, so a failed models write still keeps the whole ride.
        retryLeftovers(cp.takeUnless { saveCheckpoint(it) })
    }

    /** Empties one ride type; false when it could not be persisted (inactive store or write error). */
    @Synchronized fun resetType(indoor: Boolean): Boolean {
        retryLeftovers()
        return commit(withType(indoor, TypeData()).copy(corruptionNoticeAtMs = null))
    }
}
