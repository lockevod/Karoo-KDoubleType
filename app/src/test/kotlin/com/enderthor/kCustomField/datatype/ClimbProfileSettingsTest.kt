package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class ClimbProfileSettingsTest {
    private val defStrip = listOf(KarooAction.POWER3s, KarooAction.HR, KarooAction.CADENCE)

    @Test
    fun `decode tolerates unknown key and missing fields`() {
        val s = jsonWithUnknownKeys.decodeFromString<List<ClimbProfileSettings>>("""[{"index":1,"extra":true}]""").single()
        assertEquals(ClimbProfileSettings(index = 1), s)
        assertEquals(defStrip, s.strip)
    }

    @Test
    fun `strip round trips by name`() {
        val s = ClimbProfileSettings(strip = listOf(KarooAction.SPEED, KarooAction.HR, KarooAction.CADENCE))
        val back = jsonWithUnknownKeys.decodeFromString<ClimbProfileSettings>(kotlinx.serialization.json.Json.encodeToString(ClimbProfileSettings.serializer(), s))
        assertEquals(s, back)
    }

    @Test
    fun `blockMeters only 100 or 200`() {
        assertEquals(100, ClimbProfileSettings(blockMeters = 150).sanitized().blockMeters)
        assertEquals(200, ClimbProfileSettings(blockMeters = 200).sanitized().blockMeters)
    }

    @Test
    fun `strip is padded or truncated to three`() {
        assertEquals(listOf(KarooAction.SPEED, KarooAction.HR, KarooAction.CADENCE),
            ClimbProfileSettings(strip = listOf(KarooAction.SPEED)).sanitized().strip)
        val five = List(5) { KarooAction.SPEED }
        assertEquals(List(3) { KarooAction.SPEED }, ClimbProfileSettings(strip = five).sanitized().strip)
    }

    @Test
    fun `pad gives exactly two entries`() {
        val r = padClimbProfileSettings(listOf(ClimbProfileSettings(index = 0, blockMeters = 200)))
        assertEquals(2, r.size)
        assertEquals(200, r[0].blockMeters)
        assertEquals(ClimbProfileSettings(index = 1), r[1])
    }
}
