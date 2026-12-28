package com.enderthor.kCustomField.manager

import com.enderthor.kCustomField.datatype.CarouselSettings
import com.enderthor.kCustomField.datatype.GeneralSettings
import com.enderthor.kCustomField.datatype.carouselMixesSizes
import com.enderthor.kCustomField.datatype.defaultCarouselSettings
import com.enderthor.kCustomField.datatype.filterCarouselViews
import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogAndUpdateTest {
    @Test fun `nothing that locates or names the rider's route leaves`() {
        val out = LogReporter.redact(
            "2026 STATE POWER@s1 Idle\nlat=41.4863 lng=-2,31 \"longitude\": 2.17 ok\n" +
                "name=Casa-Trabajo, routePolyline=abc\nNavigatingRoute(Casa, reversed)\n" +
                "Unexpected token\nJSON input: {\"name\":\"Casa\",\"x\":1}\nat /data/user/0/x/files/a.json end"
        )
        for (s in listOf("41", "4863", "2,31", "31", "2.17", "Casa", "abc", "/data")) assertFalse("$s in $out", s in out)
        assertTrue("STATE POWER@s1 Idle" in out)
    }

    @Test fun `raw SDK events and picked file names are removed`() {
        val out = LogReporter.redact("onNext got [{\"weight\":71.5}] in bundle\nread content://com.x/Sergi%20copia.json failed")
        for (s in listOf("71.5", "copia")) assertFalse(s in out)
        assertTrue("failed" in out)
    }

    @Test fun `pieces are whole lines and together give back the file`() {
        val f = File.createTempFile("kdouble", ".log")
        try {
            f.writeText((0 until 9000).joinToString("") { "línea $it ✓ de prueba\n" })
            var from = 0L
            val all = ArrayList<Byte>()
            while (true) {
                val p = readPiece(f, from) ?: break
                assertTrue(p.size <= LogReporter.CHUNK_BYTES)
                assertEquals('\n'.code.toByte(), p.last())
                all += p.toList(); from += p.size
            }
            assertArrayEquals(f.readBytes(), all.toByteArray())
        } finally { f.delete() }
    }

    @Test fun `a file that cannot be read is an error, a deleted one is not`() {
        val dir = File.createTempFile("kdouble", "").apply { delete(); mkdir() } // exists but is not a file
        try { org.junit.Assert.assertThrows(java.io.IOException::class.java) { readPiece(dir, 0) } } finally { dir.delete() }
        assertNull(readPiece(dir, 0))
    }

    @Test fun `a piece without line breaks still advances`() {
        assertEquals(5, LogReporter.cut("abcde".toByteArray(), 5))
        assertEquals(3, LogReporter.cut("ab\ncd".toByteArray(), 5))
    }

    @Test fun `the body names the app and keeps the file's bytes`() {
        val file = byteArrayOf(0x1f, 0x8b.toByte(), 0, -1, 13, 10)
        val text = String(LogReporter.multipart("B", "a.log.gz", file, "hi"), Charsets.ISO_8859_1)
        assertTrue("name=\"app\"\r\n\r\nkdouble\r\n" in text)
        assertTrue("\r\n\r\n" + String(file, Charsets.ISO_8859_1) + "\r\n--B--\r\n" in text)
    }

    @Test fun `settings saved by 5_1_0 still decode, and the update notice is on without saving`() {
        val s = jsonWithUnknownKeys.decodeFromString<GeneralSettings>("""{"isfilelogging":true,"islogupload":false}""")
        assertTrue(s.isfilelogging); assertTrue(s.isupdatecheck)
        assertTrue(GeneralSettings().isupdatecheck); assertFalse(GeneralSettings().isfilelogging)
    }

    @Test fun `carousel 1 comes with allowed views of one size`() {
        val views = jsonWithUnknownKeys.decodeFromString<List<CarouselSettings>>(defaultCarouselSettings)[0].views
        assertTrue(views.size >= 3)
        assertEquals(views, filterCarouselViews(views))
        assertFalse(carouselMixesSizes(views))
    }

    @Test fun `update only when the published code is higher`() {
        val m = UpdateChecker.parseManifest("""{"label":"KDouble","latestVersion":"5.0.1","latestVersionCode":202612230}""")!!
        assertEquals("5.0.1", m.latestVersion)
        assertTrue(UpdateChecker.isNewer(m.latestVersionCode, 202612211))
        assertFalse(UpdateChecker.isNewer(202612211, 202612211))
        assertFalse(UpdateChecker.isNewer(202612191, 202612211))
        assertNull(UpdateChecker.parseManifest("<html>404</html>"))
        assertEquals(0, UpdateChecker.parseManifest("{}")!!.latestVersionCode)
    }
}
