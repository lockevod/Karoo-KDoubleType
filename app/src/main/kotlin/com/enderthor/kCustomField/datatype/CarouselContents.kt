package com.enderthor.kCustomField.datatype

/** Everything the carousel picker needs to show what each candidate view contains. */
data class CarouselSources(
    val double: List<DoubleFieldSettings> = emptyList(),
    val triple: List<TripleFieldSettings> = emptyList(),
    val sextuple: List<SextupleFieldSettings> = emptyList(),
    val rolling: List<OneFieldSettings> = emptyList(),
    val climb: List<ClimbFieldSettings> = emptyList(),
    val climbProfile: List<ClimbProfileSettings> = emptyList(),
    val powerHr: PowerHrSettings = PowerHrSettings(),
)

private fun <T> List<T>.at(i: Int, index: (T) -> Int): T? = firstOrNull { index(it) == i } ?: getOrNull(i)
private fun names(list: List<String>) = list.mapNotNull { n -> KarooAction.entries.firstOrNull { it.name == n } }
private val SUFFIX = listOf("-one", "-two", "-three")

/** The metrics a carousel view shows, in field order; empty when the view is unknown. */
fun carouselViewMetrics(id: String, s: CarouselSources): List<KarooAction> {
    val n = SUFFIX.indexOfFirst { id.endsWith(it) }
    return when {
        id.startsWith("custom-") -> s.double.at(n) { it.index }?.let { listOf(it.onefield.kaction, it.secondfield.kaction) }
        id.startsWith("vertical-") -> s.double.at(n + 3) { it.index }?.let { listOf(it.onefield.kaction, it.secondfield.kaction) }
        id.startsWith("triple-") -> s.triple.at(n) { it.index }?.let { listOf(it.onefield, it.secondfield, it.thirdfield).map { f -> f.kaction } }
        id.startsWith("sextuple-") -> s.sextuple.at(n) { it.index }?.let {
            listOf(it.onefield, it.secondfield, it.thirdfield, it.fourthfield, it.fifthfield, it.sixthfield).map { f -> f.kaction }
        }
        id.startsWith("rolling-") -> s.rolling.at(n) { it.index }?.let { r ->
            listOf(r.onefield, r.secondfield, r.thirdfield).filterIndexed { i, f -> i == 0 || f.isactive }.map { it.kaction }
        }
        id == "climb-one" -> s.climb.at(0) { it.index }?.let { listOf(it.onefield, it.secondfield, it.thirdfield, it.fourthfield, it.climbfield).map { f -> f.kaction } }
        id == "climbprofile-one" -> s.climbProfile.at(0) { it.index }?.stripActions()
        id == "power-one" -> names(listOf(s.powerHr.power.main) + s.powerHr.power.secondaries)
        id == "hr-one" -> listOf(KarooAction.HR) + names(s.powerHr.hr.secondaries)
        id == "powerhr-one" -> names(listOf(s.powerHr.combo.main)) + KarooAction.HR + names(s.powerHr.combo.secondaries)
        id == "speed-one" -> listOf(KarooAction.SPEED) + names(s.powerHr.speed)
        id == "speeddistance-one" -> listOf(KarooAction.SPEED, KarooAction.DISTANCE) + names(s.powerHr.speedDistance)
        id == "gears-one" -> listOf(KarooAction.GEARS) + names(s.powerHr.gears)
        else -> null
    }.orEmpty()
}
