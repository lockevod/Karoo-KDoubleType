package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import com.enderthor.kCustomField.extensions.jsonPersist
import com.enderthor.kCustomField.extensions.mergePowerHr
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerHrSettingsTest {
    @Test fun `defaults`() {
        val s = PowerHrSettings()
        assertEquals("POWER3s", s.power.main)
        assertEquals(listOf("POWER30s", "POWER_NORMALIZED", "COUPLING"), s.power.secondaries)
        assertEquals(listOf("AVERAGE_HR", "HRPERCENT", "COUPLING"), s.hr.secondaries)
        assertEquals(s, s.sanitized())
    }

    @Test fun `unknown name replaced by default at position`() {
        val s = PowerHrSettings(power = PowerFieldSettings(secondaries = listOf("POWER20m", "NOPE", "TSS"))).sanitized()
        assertEquals(listOf("POWER20m", "POWER_NORMALIZED", "TSS"), s.power.secondaries)
    }

    @Test fun `non power metric replaced and list padded`() {
        val s = PowerHrSettings(
            power = PowerFieldSettings(main = "SPEED", secondaries = listOf("CADENCE")),
            hr = HrFieldSettings(listOf("POWER", "HR_ZONE"))
        ).sanitized()
        assertEquals("POWER3s", s.power.main)
        assertEquals(listOf("POWER30s", "POWER_NORMALIZED", "COUPLING"), s.power.secondaries)
        assertEquals(listOf("AVERAGE_HR", "HR_ZONE", "COUPLING"), s.hr.secondaries)
    }

    // Settings saved before the new graphic fields existed: they get their defaults, the old ones are kept.
    @Test fun `old settings keep working`() {
        val s = jsonWithUnknownKeys.decodeFromString<PowerHrSettings>("""{"power":{"main":"POWER"},"hr":{"secondaries":["HR_ZONE","HR_ZONE","COUPLING"]}}""").sanitized()
        assertEquals(PowerHrSettings(PowerFieldSettings("POWER"), HrFieldSettings(listOf("HR_ZONE", "HR_ZONE", "COUPLING"))), s)
    }

    @Test fun `new fields are sanitized`() {
        val s = PowerHrSettings(combo = ComboFieldSettings("HR", listOf("TSS", "CADENCE")), speed = listOf("GEAR_RATIO", "SLOPE"), gears = emptyList()).sanitized()
        assertEquals(ComboFieldSettings("POWER3s", listOf("TSS", "HRPERCENT", "COUPLING")), s.combo)
        assertEquals(listOf("AVERAGE_SPEED", "SLOPE", "SPEED_LAP"), s.speed)
        assertEquals(DEFAULT_GEARS_SECONDARIES, s.gears)
        assertEquals(PowerHrSettings(), PowerHrSettings().sanitized())
    }

    @Test fun `decode tolerates unknown keys`() {
        val s = jsonWithUnknownKeys.decodeFromString<PowerHrSettings>("""{"power":{"main":"POWER","x":1},"extra":true}""")
        assertEquals("POWER", s.power.main)
        assertEquals(PowerHrSettings().hr, s.hr)
    }

    @Test fun `round trip`() {
        val s = PowerHrSettings(PowerFieldSettings("POWER5s", listOf("TSS", "IF", "COUPLING"), false), HrFieldSettings(listOf("HR_ZONE", "HR_ZONE", "COUPLING")))
        assertEquals(s, jsonWithUnknownKeys.decodeFromString<PowerHrSettings>(Json { encodeDefaults = true }.encodeToString(s)))
        assertEquals(s, s.sanitized())
    }

    // Power and HR saves merge into the stored value: neither overwrites the other, in either order.
    @Test fun `power and hr updates merge in either order`() {
        val p = PowerFieldSettings("POWER5s", listOf("TSS", "IF", "COUPLING"), false)
        val h = HrFieldSettings(listOf("HR_ZONE", "AVERAGE_HR", "HRPERCENT"))
        val expected = PowerHrSettings(p, h)
        for (stored in listOf(null, "not json", jsonPersist.encodeToString(PowerHrSettings()))) {
            val ph = mergePowerHr(mergePowerHr(stored) { it.copy(power = p) }) { it.copy(hr = h) }
            val hp = mergePowerHr(mergePowerHr(stored) { it.copy(hr = h) }) { it.copy(power = p) }
            assertEquals(expected, jsonWithUnknownKeys.decodeFromString<PowerHrSettings>(ph))
            assertEquals(expected, jsonWithUnknownKeys.decodeFromString<PowerHrSettings>(hp))
        }
    }

    @Test
    fun `speed is allowed in the power and heart rate fields`() {
        val s = PowerHrSettings(
            power = PowerFieldSettings(secondaries = listOf("SPEED", "TSS", "IF")),
            hr = HrFieldSettings(listOf("SPEED", "HR_ZONE", "COUPLING")),
            combo = ComboFieldSettings("POWER3s", listOf("TSS", "SPEED", "COUPLING")),
        ).sanitized()
        assertEquals("SPEED", s.power.secondaries[0])
        assertEquals("SPEED", s.hr.secondaries[0])
        assertEquals("SPEED", s.combo.secondaries[1])
    }
}
