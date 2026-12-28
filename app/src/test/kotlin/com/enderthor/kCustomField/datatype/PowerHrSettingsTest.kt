package com.enderthor.kCustomField.datatype

import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import com.enderthor.kCustomField.extensions.jsonPersist
import com.enderthor.kCustomField.extensions.mergePowerHr
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.enderthor.kCustomField.extensions.DESCENT_BLUES
import com.enderthor.kCustomField.extensions.descentBlue
import com.enderthor.kCustomField.extensions.climberColorRes
import com.enderthor.kCustomField.R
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
            power = PowerFieldSettings(main = "SPEED", secondaries = listOf("SLOPE")),
            hr = HrFieldSettings(listOf("SLOPE", "HR_ZONE"))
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
        val s = PowerHrSettings(combo = ComboFieldSettings("HR", listOf("TSS", "SLOPE")), speed = listOf("GEAR_RATIO", "SLOPE"), gears = emptyList()).sanitized()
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

    @Test fun `power and heart rate metrics are allowed in the three fields`() {
        val mixed = listOf("AVERAGE_HR", "POWER_NORMALIZED", "CADENCE")
        val s = PowerHrSettings(PowerFieldSettings(secondaries = mixed), HrFieldSettings(mixed), ComboFieldSettings("POWER3s", mixed)).sanitized()
        assertEquals(listOf(mixed, mixed, mixed), listOf(s.power.secondaries, s.hr.secondaries, s.combo.secondaries))
    }

    @Test fun `cell colours are on by default and switched per field`() {
        val off = PowerHrSettings().withCellZones("HR", false)
        assertEquals(emptySet<String>(), jsonWithUnknownKeys.decodeFromString<PowerHrSettings>("{}").plainCells)
        assertEquals(setOf("HR"), off.sanitized().plainCells)
        assertEquals(PowerHrSettings(), off.withCellZones("HR", true))
    }

    @Test fun `zero power or pulse has no colour`() {
        fun tinted(a: KarooAction, raw: Double?) = cellTinted(a, cellValue(a, raw))
        assertEquals(false, tinted(KarooAction.POWER3s, 0.0))
        assertEquals(false, tinted(KarooAction.AVERAGE_POWER, 0.4)) // shown as 0
        assertEquals(false, tinted(KarooAction.HR, null))
        assertEquals(false, tinted(KarooAction.SLOPE, Double.NaN))
        assertEquals(true, tinted(KarooAction.AVERAGE_POWER, 0.6))
        assertEquals(true, tinted(KarooAction.WPRIME_BALANCE, 0.0))
        assertEquals(true, tinted(KarooAction.SLOPE, -9.0))
        assertEquals(137.0, cellValue(KarooAction.AVERAGE_POWER, 137.4)!!, 0.0)
    }

    // The colour changes exactly where the number shown does, ties included; down to -3 % a descent is as flat.
    @Test fun `descent blue agrees with the grade shown`() {
        for (raw in listOf(-1.0, -2.0, -3.0, -3.04, -3.05, -3.06, -7.94, -7.95, -8.0, -15.0, 0.0, 9.0)) {
            val shown = secondaryText(KarooAction.SLOPE, raw).toDouble()
            val blue = if (shown >= -3.0) null else DESCENT_BLUES[if (shown <= -8.0) 1 else 0]
            assertEquals("blue at $raw", blue, descentBlue(raw))
            assertEquals("cell blue at $raw", blue, descentBlue(cellValue(KarooAction.SLOPE, raw)!!))
        }
        assertEquals(null, descentBlue(Double.NaN))
    }

    // Grades and colours read off the Karoo Climber's cells on a simulated ride (2026-12-28).
    @Test fun `grades take the Climber's colours`() {
        val seen = mapOf(
            -0.7 to R.color.zone1, 1.9 to R.color.zone1, 2.4 to R.color.zone2, 4.9 to R.color.zone2, // ours: green on the flat
            5.0 to R.color.zone3, 7.8 to R.color.zone3, 8.0 to R.color.zone5, 10.7 to R.color.zone5,
            11.6 to R.color.zone6, 13.3 to R.color.zone6, 15.1 to R.color.zone7, 16.8 to R.color.zone7,
        )
        for ((grade, colour) in seen) assertEquals("at $grade", colour, climberColorRes(grade))
        for (steep in listOf(19.95, 25.0, 99.5, 99.6, 100.0, Double.POSITIVE_INFINITY)) assertEquals("at $steep", R.color.zone8, climberColorRes(steep))
        assertEquals(R.color.zone7, climberColorRes(19.94))
        assertEquals(R.color.zone1, climberColorRes(Double.NaN))
    }

    // A tag must be seen on the day (white) and night (black) backgrounds, and its text on it (FieldPainter.onColor's rule).
    @Test fun `descent blues contrast with both backgrounds and their text`() {
        fun lum(c: Int) = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (shift, k) ->
            val v = ((c shr shift) and 0xFF) / 255.0
            k * if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        fun contrast(a: Double, b: Double) = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
        for (blue in DESCENT_BLUES) {
            val l = lum(blue)
            assert(contrast(l, 1.0) >= 3.0 && contrast(l, 0.0) >= 3.0) { "background: %x".format(blue) }
            assert(contrast(l, if (l < 0.179) 1.0 else 0.0) >= 4.5) { "text: %x".format(blue) }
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
