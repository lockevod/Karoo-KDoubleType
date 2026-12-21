package com.enderthor.kCustomField.datatype.coupling

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CouplingStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun dir(): File = tmp.root
    private fun store() = CouplingStore(dir(), Json)

    private fun summary(id: String, mi: Double? = 0.01) =
        RideSummary(1800.0, 150.0, 130.0, 1.0, 2.0, 3.0, 232, 1_700_000_000_000L, id, mi, 100)

    private fun cp(id: String, indoor: Boolean = true) = Checkpoint(
        id, indoor, "rp", Line(70.0, 0.4), "personal",
        SummaryAccumulator().state(), 1.0, 2, RideFtpStats().state(), 232, 1L, 2L, 3L,
    )

    private val warn = FtpWarningState(2, false, true, 232)

    @Test fun roundTrip() {
        val s = store()
        s.close(cp("a"), summary("a", 0.02), warn)
        val r = store()
        assertEquals(listOf(summary("a", 0.02)), r.history(true))
        assertEquals(listOf(0.02), r.bandMi(true))
        assertEquals(warn, r.ftpWarnings(true))
        assertTrue(r.history(false).isEmpty())
    }

    @Test fun historyCappedNewestFirst() {
        val s = store()
        for (i in 1..12) s.close(cp("s$i"), summary("s$i"), warn)
        val h = store().history(true)
        assertEquals(10, h.size)
        assertEquals("s12", h.first().sessionId)
        assertEquals("s3", h.last().sessionId)
    }

    @Test fun closeTwiceSameSession() {
        val s = store()
        s.close(cp("a"), summary("a"), warn)
        s.writeCheckpoint(cp("a"))
        s.close(cp("a"), summary("a"), warn)
        assertEquals(1, store().history(true).size)
        assertFalse(File(dir(), "checkpoint.json").exists())
    }

    @Test fun pendingCheckpointSurvivesRestart() {
        store().writeCheckpoint(cp("a"))
        val s = store()
        assertEquals(cp("a"), s.pendingCheckpoint())
        s.close(cp("a"), null, warn)
        assertNull(s.pendingCheckpoint())
    }

    @Test fun corruptModelsUsesBackup() {
        val s = store()
        s.close(cp("a"), summary("a"), warn)
        s.close(cp("b"), summary("b"), warn) // bak now holds "a" only
        File(dir(), "models.json").writeText("{not json")
        val r = store()
        assertFalse(r.corruptionNotice)
        assertEquals(listOf("a"), r.history(true).map { it.sessionId })
    }

    @Test fun bothCorruptStartsEmptyAndCopies() {
        val s = store()
        s.close(cp("a"), summary("a"), warn)
        s.close(cp("b"), summary("b"), warn)
        File(dir(), "models.json").writeText("{bad")
        File(dir(), "models.bak.json").writeText("{bad")
        val r = store()
        assertTrue(r.corruptionNotice)
        assertTrue(r.history(true).isEmpty())
        assertEquals(2, dir().list()!!.count { ".corrupt-" in it })
        assertTrue(File(dir(), "models.json").exists())
        assertTrue(File(dir(), "models.bak.json").exists())
    }

    @Test fun corruptionNoticeSurvivesBootRewriteUntilResetOrExpiry() {
        File(dir(), "models.json").writeText("{bad")
        File(dir(), "models.bak.json").writeText("{bad")
        var t = 1_000L
        val svc = CouplingStore(dir(), Json, now = { t })
        svc.writeFtpWarnings(true, warn) // the boot write that used to hide the corruption
        val ro = { CouplingStore(dir(), Json, readOnly = true, now = { t }) }
        assertTrue(ro().corruptionNotice)
        svc.close(cp("a"), summary("a"), warn)
        assertTrue(ro().corruptionNotice) // kept across later writes
        t += 8L * 24 * 3600 * 1000
        assertFalse(ro().corruptionNotice) // expired
        t = 1_000L
        assertTrue(svc.resetType(false))
        assertFalse(ro().corruptionNotice) // cleared by a reset
    }

    @Test fun readOnlyNeverCopiesCorruptFiles() {
        File(dir(), "models.json").writeText("{bad")
        File(dir(), "models.bak.json").writeText("{bad")
        val r = CouplingStore(dir(), Json, readOnly = true)
        assertTrue(r.corruptionNotice)
        assertEquals(0, dir().list()!!.count { ".corrupt-" in it })
    }

    @Test fun futureSchemaIsCorruption() {
        File(dir(), "models.json").writeText("""{"schema":2}""")
        val r = store()
        assertTrue(r.corruptionNotice)
    }

    @Test fun unknownKeysIgnored() {
        File(dir(), "models.json").writeText("""{"schema":1,"extra":5}""")
        assertFalse(store().corruptionNotice)
    }

    @Test fun accessErrorLeavesFilesAlone() {
        val m = File(dir(), "models.json").also { it.mkdir() } // reading a directory throws IOException
        val s = store()
        assertFalse(s.corruptionNotice)
        s.close(cp("a"), summary("a"), warn)
        s.writeCheckpoint(cp("a"))
        assertTrue(m.isDirectory)
        assertFalse(File(dir(), "checkpoint.json").exists())
        assertTrue(s.history(true).isEmpty())
    }

    @Test fun resetTypeOnlyThatType() {
        val s = store()
        s.close(cp("a", true), summary("a"), warn)
        s.close(cp("b", false), summary("b"), warn)
        assertTrue(s.resetType(indoor = true))
        val r = store()
        assertTrue(r.history(true).isEmpty())
        assertEquals(1, r.history(false).size)
    }

    @Test fun resetTypeOnInactiveStoreReturnsFalse() {
        File(dir(), "models.json").mkdir() // reading a directory throws IOException: store inactive
        assertFalse(store().resetType(indoor = true))
    }

    @Test fun writeFtpWarningsOnlyThatType() {
        val s = store()
        s.close(cp("a", false), summary("a"), warn)
        s.writeFtpWarnings(true, FtpWarningState(0, false, false, 250))
        val r = store()
        assertEquals(FtpWarningState(0, false, false, 250), r.ftpWarnings(true))
        assertEquals(warn, r.ftpWarnings(false))
    }

    @Test fun missingModelsCorruptBakQuarantinesBak() {
        File(dir(), "models.bak.json").writeText("{bad")
        val r = store()
        assertTrue(r.corruptionNotice)
        assertEquals(1, dir().list()!!.count { it.startsWith("models.bak.json.corrupt-") })
    }

    @Test fun checkpointReadIoErrorLeavesItAlone() {
        val c = File(dir(), "checkpoint.json").also { it.mkdir() } // reading a directory throws IOException
        val s = store()
        assertNull(s.pendingCheckpoint())
        s.writeCheckpoint(cp("a"))
        s.close(cp("a"), summary("a"), warn)
        assertTrue(c.isDirectory)
    }

    @Test fun corruptCheckpointIsCopiedBeforeOverwrite() {
        File(dir(), "checkpoint.json").writeText("{bad")
        val s = store()
        assertNull(s.pendingCheckpoint())
        s.writeCheckpoint(cp("a"))
        assertEquals(1, dir().list()!!.count { it.startsWith("checkpoint.json.corrupt-") })
        assertEquals(cp("a"), store().pendingCheckpoint())
    }

    @Test fun failedCloseKeepsOldCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("old"))
        assertNotNull(s.pendingCheckpoint())
        File(dir(), "models.json.tmp").mkdir() // forces the models write to fail
        s.close(cp("old"), summary("old"), warn)
        s.writeCheckpoint(cp("new")) // new session must not replace the unsaved one
        assertEquals(cp("old"), store().pendingCheckpoint())
        File(dir(), "models.json.tmp").delete()
        s.close(cp("old"), summary("old"), warn) // retry succeeds
        assertEquals(listOf("old"), store().history(true).map { it.sessionId })
        assertNull(store().pendingCheckpoint())
    }

    private fun failModels() = File(dir(), "models.json.tmp").mkdir()
    private fun recover() { File(dir(), "models.json.tmp").delete() }

    @Test fun failedCloseRetriesOnNextCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("a"))
        failModels()
        s.close(cp("a"), summary("a"), warn)
        recover()
        s.writeCheckpoint(cp("b"))
        assertEquals(listOf("a"), store().history(true).map { it.sessionId })
        assertEquals(cp("b"), store().pendingCheckpoint())
    }

    @Test fun failedCloseThenLaterCloseSavesBoth() {
        val s = store()
        s.writeCheckpoint(cp("a"))
        failModels()
        s.close(cp("a"), summary("a"), warn)
        recover()
        s.close(cp("b"), summary("b"), warn)
        assertEquals(listOf("b", "a"), store().history(true).map { it.sessionId })
        assertFalse(File(dir(), "checkpoint.json").exists())
    }

    @Test fun stillFailingKeepsOldCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("a"))
        failModels()
        s.close(cp("a"), summary("a"), warn)
        s.writeCheckpoint(cp("b"))
        assertEquals(cp("a"), store().pendingCheckpoint())
    }

    @Test fun restartAfterFailedCloseReturnsCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("a"))
        failModels()
        s.close(cp("a"), summary("a"), warn)
        assertEquals(cp("a"), store().pendingCheckpoint())
    }
}
