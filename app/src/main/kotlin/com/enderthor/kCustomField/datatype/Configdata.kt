package com.enderthor.kCustomField.datatype


import io.hammerhead.karooext.models.DataType
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.enderthor.kCustomField.R
import io.hammerhead.karooext.models.DataType.Field
import io.hammerhead.karooext.models.KarooEffect

import io.hammerhead.karooext.models.PlayBeepPattern

import io.hammerhead.karooext.models.UserProfile



const val RETRY_CHECK_STREAMS = 4
const val WAIT_STREAMS_SHORT = 1000L // 1 seconds
const val WAIT_STREAMS_NORMAL = 60000L // 1 minute
const val STREAM_TIMEOUT = 15000L // 15 seconds
// Streams de KSafe: el productor publica como mucho cada 15s (MONITOR_TICK_MS de sus
// trackers) vía StateFlow conflado, así que con el timeout genérico de 15s la suscripción
// caducaría en cada ciclo (churn de IPC + parpadeo a 0 al re-suscribir). El sticky debe
// cubrir timeout + delay de re-suscripción para puentear el Searching inicial del productor.
const val STREAM_TIMEOUT_KSAFE = 40000L
const val STICKY_TIMEOUT_KSAFE = 45000L
// KPower también re-emite a baja frecuencia (distinctUntilChanged sobre muestreo 1Hz), pero su
// dato es potencia: un valor congelado se nota mucho más que un total de fueling. Cuando el
// medidor deja de mandar (dejas de pedalear), KPower blanquea a NaN→Searching; aquí solo
// retenemos el último valor ~15s (sticky) para puentear el Searching transitorio de la
// re-suscripción, no 45s. El timeout va por debajo del sticky para que la re-suscripción
// entregue el valor actual antes de que el sticky caduque (sin parpadeo en valores estables).
const val STREAM_TIMEOUT_KPOWER = 12000L
const val STICKY_TIMEOUT_KPOWER = 15000L
const val WAIT_STREAMS_LONG = 120000L // 120 seconds
const val WAIT_STREAMS_MEDIUM = 10000L // 10 seconds
const val DEFAULT_CP = 248.0         // W, fuente única de CP por defecto
const val DEFAULT_WPRIME = 16800.0   // J, fuente única de W' por defecto



data class Quintuple<out A, out B, out C, out D, out E>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E
)

data class ClimbResultData(
    val firstFieldState: Any,
    val secondFieldState: Any,
    val thirdFieldState: Any,
    val fourthFieldState: Any,
    val climbStartFieldState: Any,
    val climbOnFieldState: Any,
    val globalConfig: ClimbGlobalConfigState
)

data class SextupleResultData(
    val firstFieldState: Any,
    val secondFieldState: Any,
    val thirdFieldState: Any,
    val fourthFieldState: Any,
    val fifthFieldState: Any,
    val sixthFieldState: Any,
    val globalConfig: SextupleGlobalConfigState
)

data class TripleResultData(
    val firstState: Any,
    val secondState: Any,
    val thirdState: Any,
    val globalConfig: TripleGlobalConfigState
)

enum class Headwind (val type: String) {
    DIFF(DataType.dataTypeId("karoo-headwind", "headwind")),SPEED(DataType.dataTypeId("karoo-headwind", "headwindSpeed"))
}

data class StreamHeadWindData(val diff: Double, val windSpeed: Double)


fun getMultiFieldsByAction(karooAction: KarooAction): Triple<String, String,Boolean>? {
    return MultiFields.entries.find { it.action == karooAction.action }?.let {
        Triple(it.left, it.right,it.onlyfirst)
    }
}

enum class MultiFields(val action: String, val left: String, val right: String, val onlyfirst: Boolean)
{
    PEDAL(DataType.Type.PEDAL_SMOOTHNESS, Field.PEDAL_SMOOTHNESS_LEFT, Field.PEDAL_SMOOTHNESS_RIGHT, false),
    TORQUE(DataType.Type.TORQUE_EFFECTIVENESS, Field.TORQUE_EFFECTIVENESS_LEFT, Field.TORQUE_EFFECTIVENESS_RIGHT, false),
    PEDAL_BALANCE(DataType.Type.PEDAL_POWER_BALANCE, Field.PEDAL_POWER_BALANCE_LEFT, Field.PEDAL_POWER_BALANCE_LEFT, true),
    AVERAGE_PEDAL_BALANCE(DataType.Type.AVERAGE_PEDAL_POWER_BALANCE, Field.PEDAL_POWER_BALANCE_LEFT, Field.PEDAL_POWER_BALANCE_LEFT, true),
}

// Campos de balance L/R nativos: comparten el coloreo por desequilibrio. (KPower ya no
// publica balance como stream; lo muestra el Karoo de forma nativa y lo escribe al FIT.)
fun isPedalBalanceAction(name: String): Boolean =
    name == "PEDAL_BALANCE" || name == "AVERAGE_PEDAL_BALANCE"

enum class KarooAction(val action: String, val label: String, val icon: Int, val colorday: Int, val colornight: Int, val zone: String, val convert: String, val powerField: Boolean = false) {
    AVERAGE_CADENCE(DataType.Type.AVERAGE_CADENCE, "Avg Cadence", R.drawable.ic_cadence_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    AVERAGE_HR(DataType.Type.AVERAGE_HR, "Avg HR", R.drawable.ic_hr_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "heartRateZones", "none"),
    AVERAGE_PEDAL_BALANCE(DataType.Type.AVERAGE_PEDAL_POWER_BALANCE, "Avg Pedal Balance", R.drawable.ic_pedal_balance_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "pedal", "none", true),
    AVERAGE_POWER(DataType.Type.AVERAGE_POWER, "Avg Power", R.drawable.ic_power_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    AVERAGE_SPEED(DataType.Type.AVERAGE_SPEED, "Avg Speed", R.drawable.ic_speed_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "speed"),
    AVERAGE_VAM(DataType.Type.AVERAGE_VERTICAL_SPEED_30S, "Avg 30s VAM", R.drawable.ic_vam_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    ELEV_GAIN(DataType.Type.ELEVATION_GAIN, "Ascent", R.drawable.ic_ascent, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "elevation"),
    ELEV_REMAIN(DataType.Type.ELEVATION_REMAINING, "Ascent Remain", R.drawable.ic_elevation, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "elevation"),
    CADENCE(DataType.Type.CADENCE, "Cadence",R.drawable.ic_cadence,R.color.hh_success_green_700,R.color.hh_success_green_400,"none","none"),
    // Streams publicados por la extensión KSafe (inter-extension composition, igual que
    // karoo-headwind): si KSafe no está instalado o el fueling está OFF, el campo queda
    // en Searching/0 como cualquier sensor ausente. Valores enteros (g, g/h, ml, kcal);
    // los déficits (Carb Deficit / Hydration) son con signo: + falta, − sobra.
    CARBS_AVG_RATE(DataType.dataTypeId("ksafe", "carb-avg-burn-rate"), "Carb Avg g/h", R.drawable.ic_carbs, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    CARBS_DEFICIT(DataType.dataTypeId("ksafe", "carb-status"), "Carb Deficit", R.drawable.ic_carbs, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    CARBS_RATE(DataType.dataTypeId("ksafe", "carb-burn-rate"), "Carb g/h", R.drawable.ic_carbs, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    CARBS_BURNED(DataType.dataTypeId("ksafe", "carbs-burned"), "Carbs Burned", R.drawable.ic_carbs, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    CIVIL_DAWN(DataType.Type.CIVIL_DAWN, "Civil Dawn", R.drawable.ic_sunrise, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    CIVIL_DUSK(DataType.Type.CIVIL_DUSK, "Civil Dusk", R.drawable.ic_sunset, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    ELEV_LOSS(DataType.Type.ELEVATION_LOSS, "Descent", R.drawable.ic_descent, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "elevation"),
    DISTANCE(DataType.Type.DISTANCE, "Distance", R.drawable.ic_distance, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "distance"),
    DISTANCE_REMAIN(DataType.Type.DISTANCE_TO_DESTINATION, "Distance Remain", R.drawable.ic_distance_remain, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "distance"),
    DISTANCE_FROM_BOTTOM(DataType.Type.DISTANCE_FROM_BOTTOM, "Distance from Bottom", R.drawable.ic_distance_from_bottom, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    DISTANCE_TO_TOP(DataType.Type.DISTANCE_TO_TOP, "Distance to Top", R.drawable.ic_distance_to_top, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    DISTANCE_LAP(DataType.Type.DISTANCE_LAP, "Lap Distance", R.drawable.ic_distance, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "distance"),
    ELEVATION_FROM_BOTTOM(DataType.Type.ELEVATION_FROM_BOTTOM, "Elevation to Bottom", R.drawable.ic_elevation_from_bottom, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "elevation"),
    ELEVATION_TO_TOP(DataType.Type.ELEVATION_TO_TOP, "Elevation to Top", R.drawable.ic_elevation_to_top, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "elevation"),
    //FTP(DataType.dataTypeId("FTP", "FTP"), "FTP", R.drawable.ic_ftp, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    FA_SUSPENSION_STATE_FRONT(DataType.Type.SUSPENSION_STATE_FRONT, "FA Suspension Front", R.drawable.ic_suspension_front, R.color.hh_success_green_700, R.color.hh_success_green_400, "faState", "none"),
    FA_SUSPENSION_STATE_REAR(DataType.Type.SUSPENSION_STATE_REAR, "FA Suspension Rear", R.drawable.ic_suspension_rear, R.color.hh_success_green_700, R.color.hh_success_green_400, "faState", "none"),
    FA_SUSPENSION_STATE_COUNT_FRONT(DataType.Type.SUSPENSION_STATE_COUNT_FRONT, "FA Suspension Count Front", R.drawable.ic_suspension_count_front, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    FA_SUSPENSION_STATE_COUNT_REAR(DataType.Type.SUSPENSION_STATE_COUNT_REAR, "FA Suspension Count Rear", R.drawable.ic_suspension_count_rear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    FA_SUSPENSION_BIAS(DataType.Type.SUSPENSION_BIAS, "FA Suspension Bias", R.drawable.ic_suspension_bias, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    FTPG(DataType.dataTypeId("FTPG", "FTPG"), "FTP", R.drawable.ic_ftp, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    GEARS(DataType.dataTypeId("GEARS", "GEARS"), "Gears", R.drawable.ic_front_gear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    GEARS_FRONT(DataType.Type.SHIFTING_FRONT_GEAR, "Gears Front", R.drawable.ic_front_gear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    GEARS_REAR(DataType.Type.SHIFTING_REAR_GEAR, "Gears Rear", R.drawable.ic_rear_gear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    // Only in the graphic Gears field (see GRAPHIC_ONLY_ACTIONS): their stream is not one plain number.
    GEAR_RATIO(DataType.Type.SHIFTING_GEARS, "Gear Ratio", R.drawable.ic_front_gear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    GEAR_BATTERY(DataType.Type.SHIFTING_BATTERY, "Shifting Battery", R.drawable.ic_battery_charging_60, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    // Streams publicados por KGhost (inter-extension, como karoo-headwind): gap respecto
    // al "fantasma" (tu yo pasado o un ritmo fijo). Con signo: + por delante, − por detrás.
    // Emiten a ~1Hz y solo Streaming/Searching (no Idle), así que van por el camino normal,
    // sin el timeout/sticky extendido de KSafe. Valores nativos: segundos y metros crudos.
    GHOST_GAP_DIST(DataType.dataTypeId("kghost", "kghost-gap-dist"), "Ghost Gap Dist", R.drawable.ic_ghost_gap, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    GHOST_GAP_TIME(DataType.dataTypeId("kghost", "kghost-gap-time"), "Ghost Gap Time", R.drawable.ic_ghost_gap, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    SLOPE(DataType.Type.ELEVATION_GRADE, "Grade", R.drawable.ic_slope, R.color.hh_success_green_700, R.color.hh_success_green_400, "slopeZones", "none"),
    HEADWIND(DataType.dataTypeId("karoo-headwind", "headwind"), "Headwind", R.drawable.ic_no, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    HR(DataType.Type.HEART_RATE, "Heart Rate", R.drawable.ic_hr, R.color.hh_success_green_700, R.color.hh_success_green_400, "heartRateZones", "none"),
    HRPERCENT(DataType.Type.PERCENT_MAX_HR, "HR %", R.drawable.ic_hr_per, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    HR_ZONE(DataType.Type.HR_ZONE, "HR Zone", R.drawable.ic_hr_zone, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    HYDRATION_DEFICIT(DataType.dataTypeId("ksafe", "hyd-status"), "Hydration", R.drawable.ic_hydration, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    IF(DataType.Type.INTENSITY_FACTOR, "IF", R.drawable.ic_if, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    KCAL_RATE(DataType.dataTypeId("ksafe", "calories-rate"), "Kcal Rate", R.drawable.ic_calories, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    KCAL_TOTAL(DataType.dataTypeId("ksafe", "calories-total"), "Kcal Total", R.drawable.ic_calories, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    MAX_SPEED(DataType.Type.MAX_SPEED, "Max Speed", R.drawable.ic_speed_max, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "speed"),
    PEDAL(DataType.Type.PEDAL_SMOOTHNESS, "Pedal Smooth", R.drawable.ic_pedal, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none", true),
    PEDAL_BALANCE(DataType.Type.PEDAL_POWER_BALANCE, "Pedal Balance", R.drawable.ic_pedal_balance, R.color.hh_success_green_700, R.color.hh_success_green_400, "pedal", "none", true),
    POWER(DataType.Type.POWER, "Power", R.drawable.ic_power, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER3s(DataType.Type.SMOOTHED_3S_AVERAGE_POWER, "Power 3s", R.drawable.ic_power_3, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER5s(DataType.Type.SMOOTHED_5S_AVERAGE_POWER, "Power 5s", R.drawable.ic_power_3, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER30s(DataType.Type.SMOOTHED_30S_AVERAGE_POWER, "Power 30s", R.drawable.ic_power_3, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER20m(DataType.Type.SMOOTHED_20M_AVERAGE_POWER, "Power 20m", R.drawable.ic_power_20, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER_LAP(DataType.Type.POWER_LAP, "Lap Power", R.drawable.ic_power_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER_NORMALIZED(DataType.Type.NORMALIZED_POWER, "Power Normalized", R.drawable.ic_power_norm, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    POWER_ZONE(DataType.Type.POWER_ZONE, "Power Zone", R.drawable.ic_power_zone, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    SPEED(DataType.Type.SPEED, "Speed", R.drawable.ic_speed, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "speed"),
    SPEED_LAP(DataType.Type.AVERAGE_SPEED_LAP, "Lap Speed", R.drawable.ic_speed_average, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "speed"),
    TEMPERATURE(DataType.Type.TEMPERATURE, "Temperature", R.drawable.ic_temperature, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    TIMETODEST(DataType.Type.TIME_TO_DESTINATION, "Time to Dest.", R.drawable.ic_time_to_dest, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    // "pressure" estaba en la ranura `zone` (que getColorZone no conoce → no hacía nada) en vez
    // de en `convert`, así que la conversión kPa→bar/psi de convertValue nunca se ejecutaba y el
    // campo mostraba kPa crudos, ignorando el sistema de unidades del perfil.
    TIRE_PRESSURE_FRONT(DataType.Type.TIRE_PRESSURE_FRONT, "Tire Pressure Front", R.drawable.ic_tire_pressure_front, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "pressure"),
    TIRE_PRESSURE_REAR(DataType.Type.TIRE_PRESSURE_REAR, "Tire Pressure Rear", R.drawable.ic_tire_pressure_rear, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "pressure"),
    TORQUE(DataType.Type.TORQUE_EFFECTIVENESS, "Torque", R.drawable.ic_torque, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none", true),
    TSS(DataType.Type.TRAINING_STRESS_SCORE, "TSS", R.drawable.ic_tss, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    VAM(DataType.Type.VERTICAL_SPEED, "VAM3s", R.drawable.ic_vam, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    VO2MAX(DataType.dataTypeId("vo2", "VO2max"), "VO2max", R.drawable.ic_vo2max, R.color.hh_success_green_700, R.color.hh_success_green_400, "none", "none"),
    WPRIME_BALANCE(DataType.dataTypeId("WPRIME_BALANCE", "WPRIME_BALANCE"), "W Bal %", R.drawable.ic_battery_charging_60, R.color.hh_success_green_700, R.color.hh_success_green_400, "wprimeZones", "none"),
    COUPLING(DataType.dataTypeId("coupling", "COUPLING"), "Coupling", R.drawable.ic_coupling, R.color.hh_success_green_700, R.color.hh_success_green_400, "couplingZones", "none"),
    // Streams publicados por la extensión KPower (inter-extension, como KSafe/KGhost): si
    // KPower no está instalado, o no hay medidor habilitado / no se está grabando, el campo
    // queda en Searching/blank como cualquier sensor ausente. Cada DataPoint trae un único
    // valor en Field.SINGLE (camino singleValue normal). Muestrean a 1Hz con
    // distinctUntilChanged, así que un valor estable (avg/NP/max, o potencia 0 parado) puede
    // dejar de re-emitir > timeout genérico: van por el camino con timeout/sticky extendido
    // (ver isStickyExtStream / STREAM_TIMEOUT_KSAFE en DataTypeFunctions.kt).
    // Potencia estimada (modelo físico de KPower, sin medidor):
    KP_EST_POWER(DataType.dataTypeId("kpower", "estimated-power-instant"), "KPW Est Pwr", R.drawable.ic_power, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    KP_EST_POWER_3S(DataType.dataTypeId("kpower", "estimated-power-3s"), "KPW Est Pwr 3s", R.drawable.ic_power_3, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    KP_EST_NP(DataType.dataTypeId("kpower", "estimated-power-np"), "KPW Est NP", R.drawable.ic_power_norm, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    // Medidor real ANT+ gestionado por KPower:
    KP_REAL_POWER(DataType.dataTypeId("kpower", "real-power-0"), "KPW Pwr", R.drawable.ic_power, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    KP_REAL_POWER_3S(DataType.dataTypeId("kpower", "real-3s-0"), "KPW Pwr 3s", R.drawable.ic_power_3, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    KP_REAL_NP(DataType.dataTypeId("kpower", "real-np-0"), "KPW NP", R.drawable.ic_power_norm, R.color.hh_success_green_700, R.color.hh_success_green_400, "powerZones", "none"),
    // NOTA: cadence, torque (instant/avg/max), balance L/R, torque-effectiveness y pedal-smoothness ya NO
    // se consumen vía stream. El Karoo los muestra de forma nativa para un medidor emparejado
    // (TORQUE / AVERAGE_TORQUE / MAX_TORQUE / PEDAL_POWER_BALANCE / TORQUE_EFFECTIVENESS /
    // PEDAL_SMOOTHNESS) y KPower los escribe al FIT, pero ya no publica streams propios para ellos.
}

/** Metrics the generic fields cannot show: hidden from their pickers. */
val GRAPHIC_ONLY_ACTIONS = setOf(KarooAction.GEAR_RATIO, KarooAction.GEAR_BATTERY)

@Serializable
enum class BellBeepPattern(val displayName: String, val tones: List<PlayBeepPattern.Tone>) {

    BELL4("Medium", listOf(
        PlayBeepPattern.Tone(3_800, 900),
        PlayBeepPattern.Tone(0, 300),
        PlayBeepPattern.Tone(3_800, 1000),
    )),
    BELL5(
        "High", listOf(
            PlayBeepPattern.Tone(3_550, 900),
            PlayBeepPattern.Tone(0, 300),
            PlayBeepPattern.Tone(3_550, 1000),
        )),
}


@Serializable
enum class KarooKey(val action: KarooEffect, val label: String) {
    BELL4(PlayBeepPattern(BellBeepPattern.BELL4.tones), "Medium"),
    BELL5(PlayBeepPattern(BellBeepPattern.BELL5.tones), "High"),
}


enum class FieldSize {
    SMALL, MEDIUM, LARGE, EXTRA_LARGE;
}

data class FieldSizeRange(val name: FieldSize, val min: Int, val max: Int)


@Serializable
enum class FieldPosition {
    LEFT, CENTER, RIGHT;
}

@Serializable
data class RollingTime(val id : String, val name: String, var time: Long)

// Los defaults de kaction permiten que coerceInputValues (Extensions.kt) sustituya un valor
// de KarooAction eliminado/renombrado por el default en vez de tirar toda la configuración.
@Serializable
data class OneFieldType(val kaction: KarooAction = KarooAction.HR, val iszone: Boolean = false, val isactive: Boolean = false)

@Serializable
data class OneFieldSettings(
    var index: Int = 0,
    var onefield: OneFieldType = OneFieldType(KarooAction.HR, true, true),
    var secondfield: OneFieldType = OneFieldType(KarooAction.CADENCE,
        iszone = false,
        isactive = false
    ),
    var thirdfield: OneFieldType = OneFieldType(KarooAction.POWER, false, isactive = false),
    var rollingtime: RollingTime = RollingTime("ZERO","0",0L),
    var isextratime: Boolean = false,
)


@Serializable
data class SmartFieldSettings(
    var index: Int = 0,
    var onefield: OneFieldType = OneFieldType(KarooAction.HR, true, true),
    var secondfield: OneFieldType = OneFieldType(KarooAction.CADENCE, false,false),
    var thirdfield: OneFieldType = OneFieldType(KarooAction.POWER, false,false),
    var fourthfield: OneFieldType = OneFieldType(KarooAction.POWER, false,false),
    var rollingfield: OneFieldSettings = OneFieldSettings(),
    var indexRolling: Int = 0,
)

@Serializable
data class DoubleFieldType(val kaction: KarooAction = KarooAction.SPEED,  val iszone: Boolean = false)

@Serializable
data class DoubleFieldSettings(
    var index: Int = 0,
    var onefield: DoubleFieldType = DoubleFieldType(KarooAction.SPEED, false),
    var secondfield: DoubleFieldType = DoubleFieldType(KarooAction.SLOPE, true),
    val ishorizontal: Boolean = true,
    val isenabled: Boolean = true,
    val hideEmpty: Boolean = false,
    )

//ADDED
@Serializable
data class SextupleFieldSettings(
    var index: Int = 0,
    var onefield: DoubleFieldType = DoubleFieldType(KarooAction.SPEED, false),
    var secondfield: DoubleFieldType = DoubleFieldType(KarooAction.SLOPE, true),
    var thirdfield: DoubleFieldType = DoubleFieldType(KarooAction.CADENCE, false),
    var fourthfield: DoubleFieldType = DoubleFieldType(KarooAction.POWER3s, true),
    var fifthfield: DoubleFieldType = DoubleFieldType(KarooAction.HR, true),
    var sixthfield: DoubleFieldType = DoubleFieldType(KarooAction.AVERAGE_POWER, true),
    //val ishorizontal: Boolean = true,
    val isenabled: Boolean = true,
)

@Serializable
data class TripleFieldSettings(
    var index: Int = 0,
    var onefield: DoubleFieldType = DoubleFieldType(KarooAction.ELEV_GAIN, false),
    var secondfield: DoubleFieldType = DoubleFieldType(KarooAction.ELEV_LOSS, false),
    var thirdfield: DoubleFieldType = DoubleFieldType(KarooAction.SLOPE, true),
    val ishorizontal: Boolean = true,
    val hideEmpty: Boolean = false,
)

@Serializable
data class ClimbFieldSettings(
    var index: Int = 0,
    var onefield: DoubleFieldType = DoubleFieldType(KarooAction.SPEED, false),
    var secondfield: DoubleFieldType = DoubleFieldType(KarooAction.SLOPE, true),
    var thirdfield: DoubleFieldType = DoubleFieldType(KarooAction.CADENCE, false),
    var fourthfield: DoubleFieldType = DoubleFieldType(KarooAction.POWER3s, true),
    var climbfield: DoubleFieldType = DoubleFieldType(KarooAction.HR, true),
    var climbOnfield: DoubleFieldType = DoubleFieldType(KarooAction.DISTANCE_TO_TOP, false),
    val isenabled: Boolean = true,
    val isAlwaysClimbPos: Boolean = false,
    val isfirsthorizontal: Boolean = true,
    val issecondhorizontal: Boolean = true,
)

@Serializable
data class powerSettings(
    val powerLoss: String = "2.2",
    val rollingResistanceCoefficient: String = "0.0095",
    val bikeMass: String = "14.0",
    val surface: String = "1.05"
)

@Serializable
data class WPrimeBalanceSettings(
    val criticalPower: String = DEFAULT_CP.toInt().toString(),        // CP por defecto desde constante
    val wPrime: String = DEFAULT_WPRIME.toInt().toString(),           // W' por defecto desde constante
    val useUserFTPAsCP: Boolean = true,
    val useVisualZones: Boolean = true
)

@Serializable
enum class RefreshTime( val time: Long) {
    HALF (200L),  MID(800L) , EXTRA_ROLLING(200L),
}

enum class Delay( val time: Long) {
    // PREVIEW_GRACE: margen entre que el host cancela el emitter de un preview y que apagamos
    // su scope. Cancelar en el acto dejaba el editor de perfiles en blanco; no cancelar nunca
    // dejaba un previewFlow por datatype vivo el resto de la sesión.
    // VIEW_UPDATE: hueco mínimo entre dos emitter.updateView de una vista (ver ViewPacer).
    // karoo-ext 1.1.10 descarta cualquier update a < 900 ms del último aceptado ("~1Hz with 100ms
    // for slop"); 950 deja 50 ms de margen entre su reloj de pared y nuestro elapsedRealtime.
    PREVIEW (2000L), PREVIEW_GRACE (10000L), RETRY_SHORT (1500L), RETRY_LONG (6000L), VIEW_UPDATE (950L),
}

@Serializable
data class GeneralSettings(
    val iscenteralign: FieldPosition = FieldPosition.RIGHT,
    val iscentervertical: FieldPosition = FieldPosition.CENTER,
    val ispalettezwift: Boolean = false,
    val iscenterkaroo: Boolean = false,
    val isheadwindenabled: Boolean = false,
    // Toggles para mostrar/ocultar en los desplegables los campos de extensiones (como headwind).
    // Default ON: estos campos pintan "---" sin la extensión (no rompen), así que se muestran por
    // defecto y el rider los apaga para descongestionar el picker si no usa KPower/KGhost.
    val iskpowerenabled: Boolean = true,
    val iskghostenabled: Boolean = true,
    val refreshCustom: RefreshTime = RefreshTime.HALF,
    val refreshRolling: RefreshTime = RefreshTime.HALF,
    val isdivider: Boolean = true,
    val bellBeepKey: KarooKey = KarooKey.BELL4,
    val distanceWithDecimals: Boolean = false,
    val isfilelogging: Boolean = false, // on = also sent to the developer (LogUploader)
    val isupdatecheck: Boolean = true,
)
//############################## CHECK
data class GlobalConfigState(
    val settings: List<DoubleFieldSettings>,
    val generalSettings: GeneralSettings,
    val userProfile: UserProfile? = null
)

data class SextupleGlobalConfigState(
    val settings: List<SextupleFieldSettings>,
    val generalSettings: GeneralSettings,
    val userProfile: UserProfile? = null
)

data class TripleGlobalConfigState(
    val settings: List<TripleFieldSettings>,
    val generalSettings: GeneralSettings,
    val userProfile: UserProfile? = null
)

data class ClimbGlobalConfigState(
    val settings: List<ClimbFieldSettings>,
    val generalSettings: GeneralSettings,
    val userProfile: UserProfile? = null
)


val defaultGeneralSettings = Json.encodeToString(GeneralSettings())
val previewDoubleFieldSettings = listOf(DoubleFieldSettings(index=0),DoubleFieldSettings(1, DoubleFieldType(KarooAction.CADENCE, false),DoubleFieldType(KarooAction.POWER3s, true),true,true),DoubleFieldSettings(2, DoubleFieldType(KarooAction.IF, false),DoubleFieldType(KarooAction.TSS, false),false,true),DoubleFieldSettings(3, DoubleFieldType(KarooAction.ELEV_GAIN, false),DoubleFieldType(KarooAction.ELEV_REMAIN,false),false,true),DoubleFieldSettings(4, DoubleFieldType(KarooAction.PEDAL_BALANCE, false),DoubleFieldType(KarooAction.AVERAGE_PEDAL_BALANCE, true),false,true),DoubleFieldSettings(5, DoubleFieldType(KarooAction.CADENCE, false),DoubleFieldType(KarooAction.WPRIME_BALANCE, true),false,true))
val previewSextupleFieldSettings = listOf(SextupleFieldSettings(index=0),SextupleFieldSettings(1, DoubleFieldType(KarooAction.SPEED, false),DoubleFieldType(KarooAction.SLOPE, true),DoubleFieldType(KarooAction.CADENCE, false),DoubleFieldType(KarooAction.POWER3s, true),DoubleFieldType(KarooAction.HR, true), sixthfield = DoubleFieldType(KarooAction.AVERAGE_POWER, true),true), SextupleFieldSettings(2, DoubleFieldType(KarooAction.SPEED, false),DoubleFieldType(KarooAction.SLOPE, true),DoubleFieldType(KarooAction.CADENCE, false),DoubleFieldType(KarooAction.POWER3s, true),DoubleFieldType(KarooAction.HR, true), sixthfield = DoubleFieldType(KarooAction.AVERAGE_POWER, true),true))
val previewTripleFieldSettings = listOf(
    TripleFieldSettings(index = 0),
    TripleFieldSettings(1, DoubleFieldType(KarooAction.SPEED, false), DoubleFieldType(KarooAction.CADENCE, false), DoubleFieldType(KarooAction.POWER3s, true), true),
    TripleFieldSettings(2, DoubleFieldType(KarooAction.HR, true), DoubleFieldType(KarooAction.POWER3s, true), DoubleFieldType(KarooAction.CADENCE, false), false)
)
val defaultTripleFieldSettings = Json.encodeToString(previewTripleFieldSettings)

@Serializable
data class CarouselSettings(
    val index: Int = 0,
    val views: List<String> = emptyList(),
    val autoTime: RollingTime = RollingTime("ZERO", "0", 0L),
    val isextratime: Boolean = false,
)

// Carousel 1 comes with views so that a new user sees what it does; all of them large (see carouselMixesSizes).
val defaultCarouselSettings = Json.encodeToString(listOf(
    CarouselSettings(0, listOf("climbprofile-one", "speed-one", "powerhr-one")),
    CarouselSettings(1),
))

@Serializable
data class ClimbProfileSettings(
    val index: Int = 0,
    val blockMeters: Int = 100,
    // KarooAction enum names as strings: an unknown/renamed name must not fail the whole decode
    val strip: List<String> = DEFAULT_CLIMB_STRIP,
    val showRouteOffClimb: Boolean = true,
    val stripZones: Boolean = true,
)

val DEFAULT_CLIMB_STRIP = listOf("POWER3s", "HR", "CADENCE")

val defaultClimbProfileSettings = Json.encodeToString(listOf(ClimbProfileSettings(0), ClimbProfileSettings(1)))

/** Known actions only, padded with the defaults to exactly 3. */
fun ClimbProfileSettings.stripActions(): List<KarooAction> {
    val known = strip.mapNotNull { n -> runCatching { KarooAction.valueOf(n) }.getOrNull() }
    return (known + DEFAULT_CLIMB_STRIP.drop(known.size).map { KarooAction.valueOf(it) }).take(3)
}

/** Values are used directly as sizes: force block to 100/200 and strip to exactly 3 valid names. */
fun ClimbProfileSettings.sanitized() = copy(
    blockMeters = if (blockMeters == 200) 200 else 100,
    strip = stripActions().map { it.name }
)

fun padClimbProfileSettings(list: List<ClimbProfileSettings>) =
    List(2) { i -> (list.firstOrNull { it.index == i } ?: ClimbProfileSettings(index = i)).sanitized() }
val defaultDoubleFieldSettings = Json.encodeToString(previewDoubleFieldSettings)
val defaultSextupleFieldSettings = Json.encodeToString(previewSextupleFieldSettings)
val previewOneFieldSettings = listOf(OneFieldSettings(index=0),OneFieldSettings(1, OneFieldType(KarooAction.POWER_NORMALIZED, false,
    isactive = true
),OneFieldType(KarooAction.POWER20m, false, true),OneFieldType(KarooAction.SPEED, false, false),RollingTime("MED", "20s", 20000L)),OneFieldSettings(2, OneFieldType(KarooAction.DISTANCE, false, true),OneFieldType(KarooAction.DISTANCE_REMAIN, false, true),OneFieldType(KarooAction.TIMETODEST, false, true),RollingTime("MED", "20s", 20000L)))
val defaultOneFieldSettings = Json.encodeToString(previewOneFieldSettings)
val defaultPowerSettings = Json.encodeToString(powerSettings())
val defaultWPrimeBalanceSettings = Json.encodeToString(WPrimeBalanceSettings())
val previewSmartFieldSettings = listOf(SmartFieldSettings(index=0))
val defaultSmartFieldSettings = Json.encodeToString(previewSmartFieldSettings)
val previewClimbFieldSettings = listOf(ClimbFieldSettings(index=0))
val defaultClimbFieldSettings = Json.encodeToString(previewClimbFieldSettings)

val defaultRollingTimes = listOf(
    RollingTime("LOW", "5s", 5000L),
    RollingTime("LOW2","10s", 10000L),
    RollingTime("MED", "20s", 20000L),
    RollingTime("UPPER", "30s",30000L)
)
val fieldSizeRanges = listOf(
    FieldSizeRange(FieldSize.SMALL, Int.MIN_VALUE, 13),
    FieldSizeRange(FieldSize.MEDIUM, 14, 15),
    FieldSizeRange(FieldSize.LARGE, 16, 18),
    FieldSizeRange(FieldSize.EXTRA_LARGE, 19, Int.MAX_VALUE)
)
// Power / HR field settings. Names are KarooAction enum names (strings, so a renamed one cannot fail the decode).
val DEFAULT_POWER_SECONDARIES = listOf("POWER30s", "POWER_NORMALIZED", "COUPLING")
val DEFAULT_HR_SECONDARIES = listOf("AVERAGE_HR", "HRPERCENT", "COUPLING")

@Serializable
data class PowerFieldSettings(
    val main: String = "POWER3s",
    val secondaries: List<String> = DEFAULT_POWER_SECONDARIES,
    val showWPrime: Boolean = true
)

@Serializable
data class HrFieldSettings(val secondaries: List<String> = DEFAULT_HR_SECONDARIES)

val DEFAULT_COMBO_SECONDARIES = listOf("POWER_NORMALIZED", "HRPERCENT", "COUPLING")
val DEFAULT_SPEED_SECONDARIES = listOf("AVERAGE_SPEED", "MAX_SPEED", "SPEED_LAP")
val DEFAULT_SPEED_DISTANCE_SECONDARIES = listOf("AVERAGE_SPEED", "DISTANCE_REMAIN", "TIMETODEST")
val DEFAULT_GEARS_SECONDARIES = listOf("GEAR_RATIO", "CADENCE", "GEAR_BATTERY")

@Serializable
data class ComboFieldSettings(val main: String = "POWER3s", val secondaries: List<String> = DEFAULT_COMBO_SECONDARIES)

/** Every graphic field except the climb profile (stored as "powerhrsettings": it started with power and HR). */
@Serializable
data class PowerHrSettings(
    val power: PowerFieldSettings = PowerFieldSettings(),
    val hr: HrFieldSettings = HrFieldSettings(),
    val combo: ComboFieldSettings = ComboFieldSettings(),
    val speed: List<String> = DEFAULT_SPEED_SECONDARIES,
    val speedDistance: List<String> = DEFAULT_SPEED_DISTANCE_SECONDARIES,
    val gears: List<String> = DEFAULT_GEARS_SECONDARIES,
    /** Graphic fields (CustomGraphicType.Kind names) whose secondary cells are NOT coloured by zone. Empty = all coloured. */
    val plainCells: Set<String> = emptySet(),
)

fun PowerHrSettings.withCellZones(kind: String, on: Boolean) = copy(plainCells = if (on) plainCells - kind else plainCells + kind)

val POWER_MAIN_OPTIONS = listOf(KarooAction.POWER, KarooAction.POWER3s, KarooAction.POWER5s)
/** Secondaries of the Power, Heart rate and Power + HR fields: every power and every heart rate metric in all three, plus speed and cadence. */
val POWER_HR_SECONDARY_OPTIONS = listOf(
    KarooAction.POWER, KarooAction.POWER3s, KarooAction.POWER5s, KarooAction.POWER30s, KarooAction.POWER20m,
    KarooAction.AVERAGE_POWER, KarooAction.POWER_LAP, KarooAction.POWER_NORMALIZED, KarooAction.IF,
    KarooAction.TSS, KarooAction.WPRIME_BALANCE,
    KarooAction.HR, KarooAction.AVERAGE_HR, KarooAction.HRPERCENT, KarooAction.HR_ZONE,
    KarooAction.COUPLING, KarooAction.SPEED, KarooAction.CADENCE
)
val SPEED_SECONDARY_OPTIONS = listOf(
    KarooAction.AVERAGE_SPEED, KarooAction.MAX_SPEED, KarooAction.SPEED_LAP, KarooAction.DISTANCE, KarooAction.DISTANCE_LAP,
    KarooAction.DISTANCE_REMAIN, KarooAction.TIMETODEST, KarooAction.SLOPE, KarooAction.CADENCE,
)
val GEARS_SECONDARY_OPTIONS = listOf(
    KarooAction.GEAR_RATIO, KarooAction.GEAR_BATTERY, KarooAction.CADENCE, KarooAction.SPEED, KarooAction.SLOPE,
    KarooAction.POWER3s, KarooAction.HR,
)

/** Exactly 3 names, each allowed or replaced by the default at its position. */
private fun sanitizeSecondaries(names: List<String>, allowed: List<KarooAction>, defaults: List<String>): List<String> {
    val ok = allowed.map { it.name }.toSet()
    return List(3) { i -> names.getOrNull(i)?.takeIf { it in ok } ?: defaults[i] }
}

private fun sanitizeMain(name: String) = if (POWER_MAIN_OPTIONS.any { it.name == name }) name else PowerFieldSettings().main

fun PowerHrSettings.sanitized() = PowerHrSettings(
    power = power.copy(
        main = sanitizeMain(power.main),
        secondaries = sanitizeSecondaries(power.secondaries, POWER_HR_SECONDARY_OPTIONS, DEFAULT_POWER_SECONDARIES)
    ),
    hr = hr.copy(secondaries = sanitizeSecondaries(hr.secondaries, POWER_HR_SECONDARY_OPTIONS, DEFAULT_HR_SECONDARIES)),
    combo = ComboFieldSettings(sanitizeMain(combo.main), sanitizeSecondaries(combo.secondaries, POWER_HR_SECONDARY_OPTIONS, DEFAULT_COMBO_SECONDARIES)),
    speed = sanitizeSecondaries(speed, SPEED_SECONDARY_OPTIONS, DEFAULT_SPEED_SECONDARIES),
    speedDistance = sanitizeSecondaries(speedDistance, SPEED_SECONDARY_OPTIONS, DEFAULT_SPEED_DISTANCE_SECONDARIES),
    gears = sanitizeSecondaries(gears, GEARS_SECONDARY_OPTIONS, DEFAULT_GEARS_SECONDARIES),
    plainCells = plainCells,
)
