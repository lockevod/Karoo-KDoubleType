package com.enderthor.kCustomField.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.datatype.*
import com.enderthor.kCustomField.datatype.coupling.COUPLING_DIR
import com.enderthor.kCustomField.datatype.coupling.CouplingHub
import com.enderthor.kCustomField.datatype.coupling.CouplingSnapshot
import com.enderthor.kCustomField.datatype.coupling.CouplingStore
import com.enderthor.kCustomField.datatype.coupling.FtpWarningState
import com.enderthor.kCustomField.datatype.coupling.RESET_INDOOR_MARKER
import com.enderthor.kCustomField.datatype.coupling.RESET_OUTDOOR_MARKER
import com.enderthor.kCustomField.datatype.coupling.RideSummary
import com.enderthor.kCustomField.extensions.jsonWithUnknownKeys
import com.enderthor.kCustomField.extensions.updatePowerHrSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import com.enderthor.kCustomField.extensions.streamPowerHrSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class SpecialPage(val label: Int) {
    CAROUSEL(R.string.carousel_short), CLIMB(R.string.climb_profile_one), POWER(R.string.power_field), HR(R.string.hr_field),
    POWER_HR(R.string.powerhr_field), SPEED(R.string.speed_field), SPEED_DISTANCE(R.string.speeddistance_field), GEARS(R.string.gears_field)
}

@Composable
fun ConfSpecial(ctx: Context) {
    var page by rememberSaveable { mutableStateOf(SpecialPage.CAROUSEL) }
    var carousel by rememberSaveable { mutableIntStateOf(0) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 2-column picker: one tap switches field, only the chosen field's settings are shown.
        SpecialPage.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { p ->
                    PickButton(stringResource(p.label), page == p, Modifier.weight(1f)) { page = p }
                }
            }
        }
        HorizontalDivider()
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                key(page) { when (page) {
                    SpecialPage.CAROUSEL -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(R.string.carousel_one, R.string.carousel_two).forEachIndexed { i, label ->
                                PickButton(stringResource(label), carousel == i, Modifier.weight(1f)) { carousel = i }
                            }
                        }
                        key(carousel) { CarouselCard(ctx, carousel) }
                    }
                    SpecialPage.CLIMB -> ClimbProfileCard(ctx, 0)
                    SpecialPage.POWER -> PowerCard(ctx)
                    SpecialPage.HR -> CellsCard(ctx, "HR", POWER_HR_SECONDARY_OPTIONS, { it.hr.secondaries }) { s, c -> s.copy(hr = s.hr.copy(secondaries = c)) }
                    SpecialPage.POWER_HR -> CellsCard(ctx, "POWER_HR", POWER_HR_SECONDARY_OPTIONS, { it.combo.secondaries }, note = R.string.special_order_pair,
                        powerMain = { it.combo.main }, setMain = { s, m -> s.copy(combo = s.combo.copy(main = m)) },
                    ) { s, c -> s.copy(combo = s.combo.copy(secondaries = c)) }
                    SpecialPage.SPEED -> CellsCard(ctx, "SPEED", SPEED_SECONDARY_OPTIONS, { it.speed }) { s, c -> s.copy(speed = c) }
                    SpecialPage.SPEED_DISTANCE -> CellsCard(ctx, "SPEED_DISTANCE", SPEED_SECONDARY_OPTIONS, { it.speedDistance }, note = R.string.special_order_pair) { s, c -> s.copy(speedDistance = c) }
                    SpecialPage.GEARS -> CellsCard(ctx, "GEARS", GEARS_SECONDARY_OPTIONS, { it.gears }) { s, c -> s.copy(gears = c) }
                } }
            }
        }
    }
}

@Composable
private fun PickButton(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val m = modifier.heightIn(min = 48.dp)
    val text = @Composable { Text(label, maxLines = 2, textAlign = TextAlign.Center) }
    if (selected) Button(onClick = onClick, modifier = m) { text() }
    else OutlinedButton(onClick = onClick, modifier = m) { text() }
}

/** Dropdown over [allowed] built with the shared alphabetical/gated helper; returns the picked KarooAction name. */
@Composable
private fun ActionDropdown(label: String, general: GeneralSettings, allowed: List<KarooAction>, selected: String, onPick: (String) -> Unit) {
    val sel = allowed.firstOrNull { it.name == selected } ?: allowed.first()
    val options = karooActionOptions(general, sel, allowed)
    KarooKeyDropdown(
        enabled = true,
        remotekey = label,
        options = options,
        selectedOption = options.firstOrNull { it.id == sel.action } ?: options.first()
    ) { picked -> allowed.firstOrNull { it.action == picked.id }?.let { onPick(it.name) } }
}

@Composable
private fun SaveButton(onSave: () -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    FilledTonalButton(
        modifier = Modifier.fillMaxWidth().height(50.dp),
        onClick = { dialog = true; onSave() }
    ) {
        Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
        Spacer(Modifier.width(5.dp))
        Text(stringResource(R.string.save_custom))
    }
    if (dialog) SimpleOkDialog(show = true, onDismiss = { dialog = false }, text = { Text(stringResource(R.string.settings_saved)) })
}

@Composable
private fun PowerCard(ctx: Context) {
    val scope = rememberCoroutineScope()
    // Null until read: saving before that would store the defaults.
    var loaded by remember { mutableStateOf<PowerFieldSettings?>(null) }
    var cellZones by remember { mutableStateOf(true) }
    var general by remember { mutableStateOf(GeneralSettings()) }
    LaunchedEffect(Unit) { ctx.streamPowerHrSettings().first().let { cellZones = "POWER" !in it.plainCells; loaded = it.power } }
    LaunchedEffect(Unit) { ctx.streamGeneralSettings().collect { general = it } }
    val s = loaded ?: return

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionDropdown(stringResource(R.string.special_power_main), general, POWER_MAIN_OPTIONS, s.main) { loaded = s.copy(main = it) }
        s.secondaries.forEachIndexed { i, name ->
            ActionDropdown(stringResource(R.string.special_secondary, i + 1), general, POWER_HR_SECONDARY_OPTIONS, name) { pick ->
                loaded = s.copy(secondaries = s.secondaries.mapIndexed { j, n -> if (j == i) pick else n })
            }
        }
        Text(stringResource(R.string.special_order), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = s.showWPrime, onCheckedChange = { loaded = s.copy(showWPrime = it) })
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.special_wprime))
        }
        // Merged into the stored settings in one transaction: the other cards save independently.
        CellZonesSwitch(cellZones) { cellZones = it }
        SaveButton { val p = s; val z = cellZones; scope.launch { updatePowerHrSettings(ctx) { it.copy(power = p).withCellZones("POWER", z) } } }
    }
}

@Composable
private fun CellZonesSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Switch(checked = checked, onCheckedChange = onChange)
    Spacer(Modifier.width(10.dp))
    Text(stringResource(R.string.special_cell_zones))
}

/** Settings of a graphic field ([kind] = its CustomGraphicType.Kind name) with three secondary metrics and, optionally, a choice of power for the main value. */
@Composable
private fun CellsCard(
    ctx: Context, kind: String, options: List<KarooAction>, cells: (PowerHrSettings) -> List<String>, note: Int = R.string.special_order,
    powerMain: ((PowerHrSettings) -> String)? = null, setMain: (PowerHrSettings, String) -> PowerHrSettings = { s, _ -> s },
    setCells: (PowerHrSettings, List<String>) -> PowerHrSettings,
) {
    val scope = rememberCoroutineScope()
    // Null until read: saving before that would store the defaults.
    var loaded by remember { mutableStateOf<PowerHrSettings?>(null) }
    var general by remember { mutableStateOf(GeneralSettings()) }
    LaunchedEffect(Unit) { loaded = ctx.streamPowerHrSettings().first() }
    LaunchedEffect(Unit) { ctx.streamGeneralSettings().collect { general = it } }
    val s = loaded ?: return

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (powerMain != null) ActionDropdown(stringResource(R.string.special_power_main), general, POWER_MAIN_OPTIONS, powerMain(s)) { loaded = setMain(s, it) }
        val names = cells(s)
        names.forEachIndexed { i, name ->
            ActionDropdown(stringResource(R.string.special_secondary, i + 1), general, options, name) { pick ->
                loaded = setCells(s, names.mapIndexed { j, n -> if (j == i) pick else n })
            }
        }
        Text(stringResource(note), style = MaterialTheme.typography.bodySmall)
        CellZonesSwitch(kind !in s.plainCells) { loaded = s.withCellZones(kind, it) }
        SaveButton {
            val edited = s
            scope.launch { updatePowerHrSettings(ctx) { stored ->
                setCells(if (powerMain != null) setMain(stored, powerMain(edited)) else stored, cells(edited)).withCellZones(kind, kind !in edited.plainCells)
            } }
        }
    }
}

private class CouplingView(
    val history: List<RideSummary>, val ftp: FtpWarningState, val resetPending: Boolean,
)

private class CouplingFiles(val indoor: CouplingView, val outdoor: CouplingView, val corruption: Boolean)

/** Read-only: the store is only read; resets go through marker files consumed by the runner. */
private fun loadCoupling(dir: File): CouplingFiles {
    val store = CouplingStore(dir, jsonWithUnknownKeys, readOnly = true)
    fun view(indoor: Boolean) = CouplingView(
        store.history(indoor), store.ftpWarnings(indoor),
        File(dir, if (indoor) RESET_INDOOR_MARKER else RESET_OUTDOOR_MARKER).exists()
    )
    return CouplingFiles(view(true), view(false), store.corruptionNotice)
}

@Composable
fun CouplingCard(ctx: Context) {
    val dir = remember { File(ctx.filesDir, COUPLING_DIR) }
    var snap by remember { mutableStateOf<CouplingFiles?>(null) }
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) { snap = withContext(Dispatchers.IO) { loadCoupling(dir) } }

    val live by CouplingHub.snapshot.collectAsState()
    val s = snap ?: return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (s.corruption) Text(stringResource(R.string.coupling_corruption), color = MaterialTheme.colorScheme.error)
        listOf(true, false).forEach { indoor ->
            val v = if (indoor) s.indoor else s.outdoor
            Text(
                stringResource(if (indoor) R.string.coupling_indoor else R.string.coupling_outdoor),
                style = MaterialTheme.typography.titleSmall
            )
            val liveType = if (live == CouplingSnapshot.EMPTY) null else if (indoor) live.status.indoor else live.status.outdoor
            val st = liveType?.let { couplingStatusOf(it) } ?: couplingStatus(v.history, null, System.currentTimeMillis())
            Text(couplingStatusText(st))
            if (liveType?.ftpHigh ?: v.ftp.high) Text(stringResource(R.string.coupling_ftp_high))
            if (liveType?.ftpLow ?: v.ftp.low) Text(stringResource(R.string.coupling_ftp_low))
            if (v.resetPending) Text(stringResource(R.string.coupling_reset_pending))
            OutlinedButton(onClick = { confirm = indoor }) { Text(stringResource(R.string.coupling_reset)) }
        }
    }

    confirm?.let { indoor ->
        val kind = stringResource(if (indoor) R.string.coupling_indoor else R.string.coupling_outdoor)
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(stringResource(R.string.coupling_reset_confirm, kind)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            dir.mkdirs()
                            File(dir, if (indoor) RESET_INDOOR_MARKER else RESET_OUTDOOR_MARKER).createNewFile()
                        }
                        reload++
                    }
                }) { Text(stringResource(R.string.coupling_reset)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@Composable
private fun couplingStatusText(st: CouplingStatus): String = when (st) {
    is CouplingStatus.Calibrating -> stringResource(R.string.coupling_calibrating, st.rides, com.enderthor.kCustomField.datatype.coupling.CouplingConfig.MIN_RIDES)
    CouplingStatus.Personal -> stringResource(R.string.coupling_personal)
    CouplingStatus.PersonalPendingProfile -> stringResource(R.string.coupling_personal_pending)
    is CouplingStatus.Rejected -> stringResource(R.string.coupling_rejected, stringResource(when (st.reason) {
        "low" -> R.string.coupling_reason_low
        "slope" -> R.string.coupling_reason_slope
        "high" -> R.string.coupling_reason_high
        else -> R.string.coupling_reason_other
    }))
    is CouplingStatus.Rides -> stringResource(R.string.coupling_unknown, st.rides)
}
