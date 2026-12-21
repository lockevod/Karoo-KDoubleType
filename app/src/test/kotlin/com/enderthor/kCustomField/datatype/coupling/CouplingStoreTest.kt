package com.enderthor.kCustomField.datatype.coupling

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CouplingStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun dir(): File = tmp.root
    private fun store() = CouplingStore(dir(), Json)

    private fun cp(
        id: String, indoor: Boolean = true, start: Long = 1L, rideSeconds: Long = 3L,
        stats: RideFtpStatsState = RideFtpStats().state(),
    ) = Checkpoint(
        id, indoor, "rp", Line(70.0, 0.4), "personal",
        AccState(400, 150.0, 130.0, 1.0, 2.0, 3.0), 4.0, 400, stats, 232, start, 2L, rideSeconds,
    )

    /** A > 20 min ride whose pedalling was mostly below the floor: one more "FTP too high" streak step. */
    private fun lowRide(id: String, start: Long) =
        cp(id, start = start, rideSeconds = 1800, stats = RideFtpStatsState(100, 90, null, 0, 0.0, emptyList()))

    private fun cpFiles() = dir().list()!!.filter { it.startsWith("checkpoint") && it.endsWith(".json") }.sorted()
    private fun ids(s: CouplingStore = store(), indoor: Boolean = true) = s.history(indoor).map { it.sessionId }

    @Test fun roundTrip() {
        val s = store()
        s.close(cp("a"))
        val r = store()
        assertEquals(listOf("a"), ids(r))
        assertEquals(400.0, r.history(true)[0].n, 0.0)
        assertEquals(listOf(0.01), r.bandMi(true))
        assertEquals(FtpWarningState(0, false, false, 232), r.ftpWarnings(true))
        assertTrue(r.history(false).isEmpty())
    }

    @Test fun historyCappedNewestFirst() {
        val s = store()
        for (i in 1..12) s.close(cp("s$i", start = i.toLong()))
        val h = ids()
        assertEquals(10, h.size)
        assertEquals("s12", h.first())
        assertEquals("s3", h.last())
    }

    @Test fun closeTwiceSameSession() {
        val s = store()
        s.close(cp("a"))
        s.writeCheckpoint(cp("a"))
        s.close(cp("a"))
        assertEquals(1, store().history(true).size)
        assertTrue(cpFiles().isEmpty())
    }

    @Test fun checkpointSurvivesRestart() {
        store().writeCheckpoint(cp("a"))
        assertEquals(listOf("checkpoint-a.json"), cpFiles())
        val s = store()
        assertEquals(listOf(cp("a")), s.pendingCheckpoints())
        s.closeLeftovers()
        assertTrue(s.pendingCheckpoints().isEmpty())
        assertEquals(listOf("a"), ids())
    }

    @Test fun openSessionCheckpointIsNotClosed() {
        val s = store()
        s.writeCheckpoint(cp("a"))
        s.writeCheckpoint(cp("a", rideSeconds = 60))
        s.closeLeftovers()
        assertTrue(s.history(true).isEmpty())
        assertEquals(listOf(cp("a", rideSeconds = 60)), store().pendingCheckpoints())
    }

    @Test fun corruptModelsUsesBackup() {
        val s = store()
        s.close(cp("a"))
        s.close(cp("b", start = 2)) // bak now holds "a" only
        File(dir(), "models.json").writeText("{not json")
        val r = store()
        assertFalse(r.corruptionNotice)
        assertEquals(listOf("a"), r.history(true).map { it.sessionId })
    }

    @Test fun bothCorruptStartsEmptyAndCopies() {
        val s = store()
        s.close(cp("a"))
        s.close(cp("b", start = 2))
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
        svc.writeFtpWarnings(true, FtpWarningState(2, false, true, 232)) // the boot write that used to hide the corruption
        val ro = { CouplingStore(dir(), Json, readOnly = true, now = { t }) }
        assertTrue(ro().corruptionNotice)
        svc.close(cp("a"))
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
        s.close(cp("a"))
        s.writeCheckpoint(cp("a"))
        assertTrue(m.isDirectory)
        assertTrue(cpFiles().isEmpty())
        assertTrue(s.history(true).isEmpty())
    }

    @Test fun resetTypeOnlyThatType() {
        val s = store()
        s.close(cp("a", true))
        s.close(cp("b", false))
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
        s.close(cp("a", false))
        s.writeFtpWarnings(true, FtpWarningState(0, false, false, 250))
        val r = store()
        assertEquals(FtpWarningState(0, false, false, 250), r.ftpWarnings(true))
        assertEquals(FtpWarningState(0, false, false, 232), r.ftpWarnings(false))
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
        assertTrue(s.pendingCheckpoints().isEmpty())
        s.writeCheckpoint(cp("a"))
        s.close(cp("a"))
        assertTrue(c.isDirectory)
        assertEquals(listOf("a"), ids())
    }

    @Test fun corruptOneOfTwoCheckpoints() {
        File(dir(), "checkpoint-x.json").writeText("{bad")
        store().writeCheckpoint(cp("b"))
        val s = store()
        s.closeLeftovers()
        assertEquals(listOf("b"), ids())
        assertEquals(1, dir().list()!!.count { it.startsWith("checkpoint-x.json.corrupt-") })
        assertTrue(cpFiles().isEmpty())
    }

    @Test fun legacyCheckpointIsALeftover() {
        File(dir(), "checkpoint.json").writeText(Json.encodeToString(Checkpoint.serializer(), cp("old")))
        val s = store()
        assertEquals(listOf(cp("old")), s.pendingCheckpoints())
        s.closeLeftovers()
        assertEquals(listOf("old"), ids())
        assertTrue(cpFiles().isEmpty())
    }

    @Test fun restartClosesSeveralLeftoversOldestFirst() {
        // left by earlier processes (a live store would already have closed the older ones)
        for (c in listOf(cp("c", start = 3), cp("a", start = 1), cp("b", start = 2)))
            File(dir(), "checkpoint-${c.sessionId}.json").writeText(Json.encodeToString(Checkpoint.serializer(), c))
        val s = store()
        assertEquals(listOf("a", "b", "c"), s.pendingCheckpoints().map { it.sessionId })
        s.closeLeftovers()
        assertEquals(listOf("c", "b", "a"), ids())
        assertTrue(cpFiles().isEmpty())
    }

    private fun failModels() = File(dir(), "models.json.tmp").mkdir()
    private fun recover() { File(dir(), "models.json.tmp").delete() }

    @Test fun failedCloseKeepsFinalCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("a", rideSeconds = 60))
        failModels()
        s.close(cp("a", rideSeconds = 999))
        assertEquals(listOf(cp("a", rideSeconds = 999)), store().pendingCheckpoints())
    }

    // C1: a failed close followed by another failed close must keep BOTH rides on disk.
    @Test fun twoFailedClosesBothSurviveProcessDeath() {
        val s = store()
        s.writeCheckpoint(cp("a", start = 1))
        failModels()
        s.close(cp("a", start = 1))
        s.writeCheckpoint(cp("b", start = 2))
        s.close(cp("b", start = 2))
        recover()
        val r = store() // process death
        r.closeLeftovers()
        assertEquals(listOf("b", "a"), ids())
        assertTrue(cpFiles().isEmpty())
    }

    // C2: a pending failed close never blocks the next ride's checkpoints.
    @Test fun pendingCloseDoesNotBlockNextRideCheckpoints() {
        val s = store()
        s.writeCheckpoint(cp("a", start = 1))
        failModels()
        s.close(cp("a", start = 1))
        s.writeCheckpoint(cp("b", start = 2, rideSeconds = 600))
        assertEquals(listOf(cp("a", start = 1), cp("b", start = 2, rideSeconds = 600)), store().pendingCheckpoints())
    }

    @Test fun failedCloseRetriedOnNextCheckpoint() {
        val s = store()
        s.writeCheckpoint(cp("a", start = 1))
        failModels()
        s.close(cp("a", start = 1))
        recover()
        s.writeCheckpoint(cp("b", start = 2))
        assertEquals(listOf("a"), ids())
        assertEquals(listOf(cp("b", start = 2)), store().pendingCheckpoints())
    }

    @Test fun failedCloseThenLaterCloseSavesBoth() {
        val s = store()
        s.writeCheckpoint(cp("a", start = 1))
        failModels()
        s.close(cp("a", start = 1))
        recover()
        s.close(cp("b", start = 2))
        assertEquals(listOf("b", "a"), ids())
        assertTrue(cpFiles().isEmpty())
    }

    // C3: warnings are computed at apply time, so retrying an old close never drops a ride's evidence.
    @Test fun ftpEvidenceOfRetriedCloseIsKept() {
        val s = store()
        s.writeCheckpoint(lowRide("a", 1))
        failModels()
        s.close(lowRide("a", 1))
        recover()
        s.close(lowRide("b", 2))
        s.close(lowRide("c", 3))
        assertEquals(FtpWarningState(3, true, false, 232), store().ftpWarnings(true))
    }

    @Test fun readOnlyStoreNeverClosesLeftovers() {
        store().writeCheckpoint(cp("a"))
        CouplingStore(dir(), Json, readOnly = true).closeLeftovers()
        assertEquals(listOf("checkpoint-a.json"), cpFiles())
    }

    // The final state wins over the session's own older periodic file when the final save fails.
    @Test fun finalCheckpointWinsWhenItsSaveFails() {
        val s = store()
        val periodic = cp("a", rideSeconds = 60).copy(acc = AccState(100, 150.0, 130.0, 1.0, 2.0, 3.0))
        s.writeCheckpoint(periodic)
        File(dir(), "checkpoint-a.json.tmp").mkdir() // the final checkpoint write fails, models writes succeed
        s.close(lowRide("a", 1))
        val r = store()
        assertEquals(400.0, r.history(true).single().n, 0.0)
        assertEquals(1, r.ftpWarnings(true).highStreak)
        assertTrue(cpFiles().isEmpty())
    }

    @Test fun failedQuarantineCopyLeavesFileAndKeepsWorking() {
        val bad = File(dir(), "checkpoint-x.json").also { it.writeText("{bad") }
        val s = store()
        dir().setWritable(false)
        try {
            s.closeLeftovers() // copy to .corrupt- fails: must not throw
        } finally { dir().setWritable(true) }
        s.close(cp("b"))
        assertEquals(listOf("b"), ids())
        assertTrue(bad.exists())
        assertEquals(0, dir().list()!!.count { ".corrupt-" in it })
    }

    // Copy succeeds but delete fails (macOS immutable flag): only one .corrupt- copy, not one per call.
    @Test fun undeletableCorruptCheckpointIsQuarantinedOnce() {
        val bad = File(dir(), "checkpoint-x.json").also { it.writeText("{bad") }
        fun flag(f: String) = ProcessBuilder("chflags", f, bad.path).start().waitFor() == 0
        assumeTrue(flag("uchg"))
        try {
            val s = store()
            s.closeLeftovers()
            Thread.sleep(5) // a repeat copy would get a different ms stamp
            s.close(cp("b"))
            s.closeLeftovers()
        } finally { flag("nouchg") }
        assertTrue(bad.exists())
        assertEquals(1, dir().list()!!.count { ".corrupt-" in it })
    }

    @Test fun closedLeftoverIsNotReappliedAfterManySessions() {
        val s = store()
        for (i in 1..60) s.close(cp("s$i", start = i.toLong()))
        File(dir(), "checkpoint-s1.json").writeText(Json.encodeToString(Checkpoint.serializer(), cp("s1", start = 1)))
        s.closeLeftovers()
        assertEquals(10, ids().size)
        assertEquals("s60", ids().first())
        assertFalse("s1" in ids())
        assertTrue(cpFiles().isEmpty())
    }

    // The open session's own checkpoint is skipped by name: never read, so never quarantined.
    @Test fun openSessionCheckpointIsNotRead() {
        val s = store()
        s.writeCheckpoint(cp("open"))
        val own = File(dir(), "checkpoint-open.json").also { it.writeText("{bad") }
        s.closeLeftovers()
        assertTrue(s.pendingCheckpoints().isEmpty())
        assertTrue(own.exists())
        assertEquals(0, dir().list()!!.count { ".corrupt-" in it })
    }

    // A closed leftover whose delete fails is not read again on every sweep.
    @Test fun undeletableClosedLeftoverIsNotReread() {
        val f = File(dir(), "checkpoint-x.json")
        f.writeText(Json.encodeToString(Checkpoint.serializer(), cp("x")))
        fun flag(v: String) = ProcessBuilder("chflags", v, f.path).start().waitFor() == 0
        assumeTrue(flag("uchg"))
        try {
            val s = store()
            s.closeLeftovers()
            assertEquals(listOf("x"), ids())
            assertTrue(f.exists())
            assertTrue(s.pendingCheckpoints().isEmpty())
        } finally { flag("nouchg") }
    }

    // A shared store whose first load failed (inactive) is rebuilt at the next runner start; an active one is reused.
    @Test fun processStoreRebuildsOnlyWhenInactive() {
        val m = File(dir(), "models.json").also { it.mkdir() } // reading a directory throws IOException
        val first = CouplingProcess.storeFor { store() }
        assertTrue(first.inactive)
        m.delete()
        val second = CouplingProcess.storeFor { store() }
        assertFalse(second === first)
        assertFalse(second.inactive)
        assertTrue(CouplingProcess.storeFor { error("must reuse") } === second)
    }
}
