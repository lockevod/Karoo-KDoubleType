package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class ClimbProfileSettingsTest {
    private val defStrip = listOf("POWER3s", "HR", "CADENCE")

    @Test
    fun `decode tolerates unknown key and missing fields`() {
        val s = jsonWithUnknownKeys.decodeFromString<List<ClimbProfileSettings>>("""[{"index":1,"extra":true}]""").single()
        assertEquals(ClimbProfileSettings(index = 1), s)
        assertEquals(defStrip, s.strip)
    }

    @Test
    fun `strip is coloured unless switched off`() {
        assertEquals(true, jsonWithUnknownKeys.decodeFromString<ClimbProfileSettings>("""{"index":0}""").stripZones)
        assertEquals(false, padClimbProfileSettings(listOf(ClimbProfileSettings(0, stripZones = false)))[0].stripZones)
    }

    @Test
    fun `strip round trips by name`() {
        val s = ClimbProfileSettings(strip = listOf("SPEED", "HR", "CADENCE"))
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
        assertEquals(listOf("SPEED", "HR", "CADENCE"),
            ClimbProfileSettings(strip = listOf("SPEED")).sanitized().strip)
        val five = List(5) { "SPEED" }
        assertEquals(List(3) { "SPEED" }, ClimbProfileSettings(strip = five).sanitized().strip)
    }

    @Test
    fun `pad gives exactly two entries`() {
        val r = padClimbProfileSettings(listOf(ClimbProfileSettings(index = 0, blockMeters = 200)))
        assertEquals(2, r.size)
        assertEquals(200, r[0].blockMeters)
        assertEquals(ClimbProfileSettings(index = 1), r[1])
    }

    @Test
    fun `unknown strip name keeps other fields and is dropped and padded`() {
        val json = """[{"index":0,"blockMeters":200,"showRouteOffClimb":false,"strip":["GONE","SPEED"]}]"""
        val s = jsonWithUnknownKeys.decodeFromString<List<ClimbProfileSettings>>(json).single()
        assertEquals(200, s.blockMeters)
        assertEquals(false, s.showRouteOffClimb)
        assertEquals(listOf(KarooAction.SPEED, KarooAction.HR, KarooAction.CADENCE), s.stripActions())
    }
}
