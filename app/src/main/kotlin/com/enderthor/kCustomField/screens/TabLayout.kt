@file:Suppress("UNUSED_VALUE", "UNUSED_IMPORT", "DEPRECATION", "UNUSED_EXPRESSION", "UNUSED_VARIABLE", "RedundantUnitReturnType", "ASSIGNED_BUT_NEVER_ACCESSED_VARIABLE")

package com.enderthor.kCustomField.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import kotlin.math.abs

import kotlinx.coroutines.launch
import timber.log.Timber
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import android.widget.Toast
import com.enderthor.kCustomField.manager.BackupStorage

import com.enderthor.kCustomField.datatype.*
import com.enderthor.kCustomField.extensions.*
import com.enderthor.kCustomField.manager.ImportExportManager
import com.enderthor.kCustomField.manager.LogReporter
import com.enderthor.kCustomField.manager.ManualLogSend
import com.enderthor.kCustomField.manager.installId
import com.enderthor.kCustomField.R
import kotlinx.coroutines.flow.first


val alignmentOptions = listOf(FieldPosition.LEFT, FieldPosition.CENTER, FieldPosition.RIGHT)
val bellOptions = listOf(KarooKey.BELL4, KarooKey.BELL5)
val timeOptions = defaultRollingTimes

@Composable
fun TabLayout() {
    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        stringResource(R.string.tab_field),
        stringResource(R.string.tab_3field),
        stringResource(R.string.tab_6field),
        stringResource(R.string.tab_rolling),
        stringResource(R.string.tab_special),
        stringResource(R.string.tab_smart),
        stringResource(R.string.tab_wbal),
        stringResource(R.string.tab_config)
    )
    val ctx = LocalContext.current



    Column(modifier = Modifier.fillMaxSize()) {

        ScrollableTabRowWithIndicators(
            selectedTabIndex = selectedTabIndex,
            tabs = tabs,
            onTabSelected = { selectedTabIndex = it }
        )

       /* TabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = Modifier.fillMaxWidth(),
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTabIndex == index,
                    modifier = Modifier.fillMaxWidth().padding(0.dp),
                    onClick = { selectedTabIndex = index },
                    text = { Text(text = title, fontSize = 10.sp, maxLines=1 ) },
                )
            }
        }

        TabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = Modifier.fillMaxWidth()
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTabIndex == index,
                    onClick = { selectedTabIndex = index },
                    modifier = Modifier.weight(1f),
                    text = {
                        Text(
                            text = title,
                            fontSize = 10.sp,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                    }
                )
            }
        }
        */


            when (selectedTabIndex) {
                0 -> ConfFields(ctx)
                1 -> ConfTripleFields(ctx)
                2 -> Conf6Fields(ctx)
                3 -> ConfRolling(ctx)
                4 -> ConfSpecial(ctx)
                5 -> ConfSmart(ctx)
                6 -> ConfWBal(ctx)
                7 -> ConfGeneral()

            }

    }
}
@Composable
fun ScrollableTabRowWithIndicators(
    selectedTabIndex: Int,
    tabs: List<String>,
    onTabSelected: (Int) -> Unit
) {
    Box {
        ScrollableTabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = Modifier.fillMaxWidth(),
            edgePadding = 8.dp,
            indicator = { tabPositions ->
                if (tabPositions.isNotEmpty()) {
                    TabRowDefaults.PrimaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTabIndex]),
                        width = tabPositions[selectedTabIndex].width,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            divider = {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                )
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTabIndex == index,
                    onClick = { onTabSelected(index) },
                    text = {
                        Text(
                            text = title,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            color = if (selectedTabIndex == index)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurface
                        )
                    }
                )
            }
        }

        // Indicador izquierdo - limitado a la altura de la tab
        Box(
            modifier = Modifier
                .height(48.dp) // Altura fija para tabs
                .width(24.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surface,
                            Color.Transparent
                        )
                    )
                )
        )

        // Indicador derecho - limitado a la altura de la tab
        Box(
            modifier = Modifier
                .height(48.dp) // Altura fija para tabs
                .width(24.dp)
                .align(Alignment.TopEnd)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
        )

        // Íconos posicionados correctamente dentro de la altura de la tab
        Icon(
            imageVector = Icons.Filled.ArrowBack,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp)
                .size(16.dp), // Tamaño más pequeño
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )

        Icon(
            imageVector = Icons.Filled.ArrowForward,
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 4.dp)
                .size(16.dp), // Tamaño más pequeño
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfRolling(ctx: Context) {

    val coroutineScope = rememberCoroutineScope()


    var savedDialogVisible by remember { mutableStateOf(false) }
    val oneFieldSettingsList = remember { mutableStateListOf(OneFieldSettings(), OneFieldSettings()) }
    var generalSettings by remember { mutableStateOf(GeneralSettings()) }

    // Añadir stream de configuración general
    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            generalSettings = settings
        }
    }

    LaunchedEffect(Unit) {
        ctx.streamOneFieldSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                oneFieldSettingsList.clear()
                oneFieldSettingsList.addAll(settings)
            }
        }
    }

    val oneFieldSettingsDerived = remember {
        derivedStateOf { oneFieldSettingsList.toList() }
    }


    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            oneFieldSettingsDerived.value.forEachIndexed { index, oneFieldSettings ->
                if (index >= 1) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.rolling_warning),
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                TopAppBar(title = { Text(stringResource(R.string.rolling_field_title, index + 1)) })
                DropdownOneField(
                    enabled = true,
                    firstpos = true,
                    label = stringResource(R.string.first_field),
                    action = oneFieldSettings.onefield,
                    generalSettings = generalSettings
                ) { newAction ->
                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else oneFieldSettings.onefield.iszone
                    val updatednewAction = newAction.copy(iszone = updatedZone)
                    oneFieldSettingsList[index] =
                        oneFieldSettings.copy(onefield = updatednewAction)
                }
                ZoneMultiSwitch(
                    0,
                    oneFieldSettings.onefield.iszone,
                    oneFieldSettings.onefield.kaction.zone != "none"
                ) { newZone ->
                    oneFieldSettingsList[index].onefield =
                        oneFieldSettings.onefield.copy(iszone = newZone)
                }
                DropdownOneField(
                    enabled = true,
                    firstpos = false,
                    label = stringResource(R.string.second_field),
                    action = oneFieldSettings.secondfield,
                    generalSettings = generalSettings
                ) { newAction ->

                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else oneFieldSettings.secondfield.iszone
                    val updatednewAction = newAction.copy(iszone = updatedZone)
                    // Timber.d("NEW ACTION SECONDFIELD $updatednewAction")
                    oneFieldSettingsList[index] =
                        oneFieldSettings.copy(secondfield = updatednewAction)
                    if (!newAction.isactive) {
                        val noneThirdField = oneFieldSettings.thirdfield.copy(
                            isactive = false,
                            kaction = newAction.kaction
                        )
                        oneFieldSettingsList[index] = oneFieldSettings.copy(
                            secondfield = updatednewAction,
                            thirdfield = noneThirdField
                        )
                    } else {
                        oneFieldSettingsList[index] = oneFieldSettings.copy(secondfield = updatednewAction)
                    }
                }
                ZoneMultiSwitch(
                    0,
                    oneFieldSettings.secondfield.iszone,
                    oneFieldSettings.secondfield.kaction.zone != "none"
                ) { newZone ->
                    oneFieldSettingsList[index].secondfield =
                        oneFieldSettings.secondfield.copy(iszone = newZone)
                }
                DropdownOneField(
                    firstpos = false,
                    label = stringResource(R.string.third_field),
                    action = oneFieldSettings.thirdfield,
                    enabled = oneFieldSettings.secondfield.isactive,
                    generalSettings = generalSettings
                ) { newAction ->
                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else oneFieldSettings.thirdfield.iszone
                    val updatednewAction = newAction.copy(iszone = updatedZone)
                    oneFieldSettingsList[index] =
                        oneFieldSettings.copy(thirdfield = updatednewAction)
                }
                ZoneMultiSwitch(
                    0,
                    oneFieldSettings.thirdfield.iszone,
                    oneFieldSettings.thirdfield.kaction.zone != "none"
                ) { newZone ->
                    oneFieldSettingsList[index].thirdfield =
                        oneFieldSettings.thirdfield.copy(iszone = newZone)
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rolling_time_question))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MultiToggleButton(
                        enabled = oneFieldSettings.secondfield.isactive,
                        currentSelection = if (oneFieldSettings.secondfield.isactive) timeOptions.indexOf(
                            oneFieldSettings.rollingtime
                        ) else 0,
                        toggleStates = timeOptions.map { it.name },
                        onToggleChange = {
                            oneFieldSettingsList[index] =
                                oneFieldSettingsList[index].copy(rollingtime = timeOptions[it])
                        })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = oneFieldSettings.isextratime, onCheckedChange = {
                        oneFieldSettingsList[index] = oneFieldSettingsList[index].copy(isextratime = it)
                    })
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(stringResource(R.string.enable_extra_time))
                }


                if (!oneFieldSettings.secondfield.isactive) oneFieldSettingsList[index] =
                    oneFieldSettingsList[index].copy(rollingtime = RollingTime("ZERO", "0", 0L))



            }


            FilledTonalButton(modifier = Modifier
                .fillMaxWidth()
                .height(50.dp), onClick = {
                coroutineScope.launch {
                    savedDialogVisible = true
                    saveOneFieldSettings(ctx, oneFieldSettingsList)
                }
            }) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_rolling_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_rolling))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfFields(ctx: Context) {

    val coroutineScope = rememberCoroutineScope()

    var savedDialogVisible by remember { mutableStateOf(false) }

    val doubleFieldSettingsList = remember { mutableStateListOf(DoubleFieldSettings(), DoubleFieldSettings(), DoubleFieldSettings(),DoubleFieldSettings(), DoubleFieldSettings()) }

    var generalSettings by remember { mutableStateOf(GeneralSettings()) }

    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            generalSettings = settings
        }
    }

    LaunchedEffect(Unit) {
        ctx.streamDoubleFieldSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                doubleFieldSettingsList.clear()
                doubleFieldSettingsList.addAll(settings)
            }
        }
    }


    val doubleFieldSettingsDerived = remember {
            derivedStateOf { doubleFieldSettingsList.toList() }
    }

    //imber.d("List size ${doubleFieldSettingsDerived.value.size} and iskaroo3 $iskaroo")

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            doubleFieldSettingsDerived.value.forEachIndexed { index, doubleFieldSettings ->
                if (index < 3 || (index in 3..5) ) {
                    if(index>4) {
                     Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.custom_warning),
                            fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    TopAppBar(title = { Text(stringResource(R.string.custom_field_title, index + 1)) })

                    DropdownDoubleField(
                        stringResource(R.string.first_field),
                        doubleFieldSettings.onefield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else doubleFieldSettings.onefield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        doubleFieldSettingsList[index] =
                            doubleFieldSettings.copy(onefield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        doubleFieldSettings.onefield.iszone,
                        doubleFieldSettings.onefield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (doubleFieldSettings.onefield.kaction.zone == "none") false else newZone
                        doubleFieldSettingsList[index] = doubleFieldSettings.copy(
                            onefield = doubleFieldSettings.onefield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.second_field),
                        doubleFieldSettings.secondfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else doubleFieldSettings.secondfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        doubleFieldSettingsList[index] =
                            doubleFieldSettings.copy(secondfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        doubleFieldSettings.secondfield.iszone,
                        doubleFieldSettings.secondfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (doubleFieldSettings.secondfield.kaction.zone == "none") false else newZone
                        doubleFieldSettingsList[index] = doubleFieldSettings.copy(
                            secondfield = doubleFieldSettings.secondfield.copy(iszone = updatedZone)
                        )
                    }
                    ZoneMultiSwitch(1, doubleFieldSettings.ishorizontal, true) { newHorizontal ->
                        doubleFieldSettingsList[index] =
                            doubleFieldSettings.copy(ishorizontal = newHorizontal)
                    }
                    ZoneMultiSwitch(4, doubleFieldSettings.hideEmpty, true) {
                        doubleFieldSettingsList[index] = doubleFieldSettings.copy(hideEmpty = it)
                    }
                }
            }

            FilledTonalButton(modifier = Modifier
                .fillMaxWidth()
                .height(50.dp), onClick = {
                coroutineScope.launch {
                    savedDialogVisible = true
                    saveDoubleFieldSettings(ctx, doubleFieldSettingsList)
                }
            }) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_custom))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}

//Triple: 3 campos de 3 metricas (horizontal o vertical)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfTripleFields(ctx: Context) {

    val coroutineScope = rememberCoroutineScope()

    var savedDialogVisible by remember { mutableStateOf(false) }

    val tripleFieldSettingsList = remember { mutableStateListOf(TripleFieldSettings(), TripleFieldSettings(), TripleFieldSettings()) }

    var generalSettings by remember { mutableStateOf(GeneralSettings()) }

    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            generalSettings = settings
        }
    }

    LaunchedEffect(Unit) {
        ctx.streamTripleFieldSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                tripleFieldSettingsList.clear()
                tripleFieldSettingsList.addAll(settings)
            }
        }
    }

    val tripleFieldSettingsDerived = remember {
        derivedStateOf { tripleFieldSettingsList.toList() }
    }

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            tripleFieldSettingsDerived.value.forEachIndexed { index, t ->
                TopAppBar(title = { Text(stringResource(R.string.custom_field_title, index + 1)) })

                DropdownDoubleField(
                    stringResource(R.string.first_field),
                    t.onefield,
                    generalSettings
                ) { newAction ->
                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else t.onefield.iszone
                    tripleFieldSettingsList[index] =
                        t.copy(onefield = newAction.copy(iszone = updatedZone))
                }
                ZoneMultiSwitch(
                    0,
                    t.onefield.iszone,
                    t.onefield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone =
                        if (t.onefield.kaction.zone == "none") false else newZone
                    tripleFieldSettingsList[index] = t.copy(
                        onefield = t.onefield.copy(iszone = updatedZone)
                    )
                }

                DropdownDoubleField(
                    stringResource(R.string.second_field),
                    t.secondfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else t.secondfield.iszone
                    tripleFieldSettingsList[index] =
                        t.copy(secondfield = newAction.copy(iszone = updatedZone))
                }
                ZoneMultiSwitch(
                    0,
                    t.secondfield.iszone,
                    t.secondfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone =
                        if (t.secondfield.kaction.zone == "none") false else newZone
                    tripleFieldSettingsList[index] = t.copy(
                        secondfield = t.secondfield.copy(iszone = updatedZone)
                    )
                }

                DropdownDoubleField(
                    stringResource(R.string.third_field),
                    t.thirdfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone =
                        if (newAction.kaction.zone == "none") false else t.thirdfield.iszone
                    tripleFieldSettingsList[index] =
                        t.copy(thirdfield = newAction.copy(iszone = updatedZone))
                }
                ZoneMultiSwitch(
                    0,
                    t.thirdfield.iszone,
                    t.thirdfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone =
                        if (t.thirdfield.kaction.zone == "none") false else newZone
                    tripleFieldSettingsList[index] = t.copy(
                        thirdfield = t.thirdfield.copy(iszone = updatedZone)
                    )
                }

                ZoneMultiSwitch(1, t.ishorizontal, true) { newHorizontal ->
                    tripleFieldSettingsList[index] = t.copy(ishorizontal = newHorizontal)
                }
                ZoneMultiSwitch(4, t.hideEmpty, true) {
                    tripleFieldSettingsList[index] = t.copy(hideEmpty = it)
                }
            }

            FilledTonalButton(modifier = Modifier
                .fillMaxWidth()
                .height(50.dp), onClick = {
                coroutineScope.launch {
                    savedDialogVisible = true
                    saveTripleFieldSettings(ctx, tripleFieldSettingsList)
                }
            }) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_custom))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}

//ADDED change doublefieldindex to hexfieldindex, add fields
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Conf6Fields(ctx: Context) {

    val coroutineScope = rememberCoroutineScope()

    var savedDialogVisible by remember { mutableStateOf(false) }

    val sextupleFieldSettingsList = remember { mutableStateListOf(SextupleFieldSettings(), SextupleFieldSettings(), SextupleFieldSettings()) }

    var generalSettings by remember { mutableStateOf(GeneralSettings()) }

    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            generalSettings = settings
        }
    }

    LaunchedEffect(Unit) {
        ctx.streamSextupleFieldSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                sextupleFieldSettingsList.clear()
                sextupleFieldSettingsList.addAll(settings)
            }
        }
    }


    val sextupleFieldSettingsDerived = remember {
        derivedStateOf { sextupleFieldSettingsList.toList() }
    }

    //imber.d("List size ${doubleFieldSettingsDerived.value.size} and iskaroo3 $iskaroo")

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            sextupleFieldSettingsDerived.value.forEachIndexed { index, sextupleFieldSettings ->
                if (index < 1 || (index in 1..2) ) {
                    TopAppBar(title = { Text(stringResource(R.string.custom_field_title, index + 1)) })

                    DropdownDoubleField(
                        stringResource(R.string.first_field),
                        sextupleFieldSettings.onefield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.onefield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(onefield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.onefield.iszone,
                        sextupleFieldSettings.onefield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.onefield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            onefield = sextupleFieldSettings.onefield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.second_field),
                        sextupleFieldSettings.secondfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.secondfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(secondfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.secondfield.iszone,
                        sextupleFieldSettings.secondfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.secondfield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            secondfield = sextupleFieldSettings.secondfield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.third_field),
                        sextupleFieldSettings.thirdfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.thirdfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(thirdfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.thirdfield.iszone,
                        sextupleFieldSettings.thirdfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.thirdfield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            thirdfield = sextupleFieldSettings.thirdfield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.fourth_field),
                        sextupleFieldSettings.fourthfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.fourthfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(fourthfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.fourthfield.iszone,
                        sextupleFieldSettings.fourthfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.fourthfield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            fourthfield = sextupleFieldSettings.fourthfield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.fifth_field),
                        sextupleFieldSettings.fifthfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.fifthfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(fifthfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.fifthfield.iszone,
                        sextupleFieldSettings.fifthfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.fifthfield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            fifthfield = sextupleFieldSettings.fifthfield.copy(iszone = updatedZone)
                        )
                    }

                    DropdownDoubleField(
                        stringResource(R.string.sixth_field),
                        sextupleFieldSettings.sixthfield,
                        generalSettings
                    ) { newAction ->
                        val updatedZone =
                            if (newAction.kaction.zone == "none") false else sextupleFieldSettings.sixthfield.iszone
                        val updatednewAction = newAction.copy(iszone = updatedZone)
                        sextupleFieldSettingsList[index] =
                            sextupleFieldSettings.copy(sixthfield = updatednewAction)
                    }
                    ZoneMultiSwitch(
                        0,
                        sextupleFieldSettings.sixthfield.iszone,
                        sextupleFieldSettings.sixthfield.kaction.zone != "none"
                    ) { newZone ->
                        val updatedZone =
                            if (sextupleFieldSettings.sixthfield.kaction.zone == "none") false else newZone
                        sextupleFieldSettingsList[index] = sextupleFieldSettings.copy(
                            sixthfield = sextupleFieldSettings.sixthfield.copy(iszone = updatedZone)
                        )
                    }

                    if(index>1) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.sextuple_warning),
                            fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                }
            }

            FilledTonalButton(modifier = Modifier
                .fillMaxWidth()
                .height(50.dp), onClick = {
                coroutineScope.launch {
                    savedDialogVisible = true
                    saveSextupleFieldSettings(ctx, sextupleFieldSettingsList)
                }
            }) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_custom))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        AlertDialog(onDismissRequest = { savedDialogVisible = false },
            confirmButton = { Button(onClick = { savedDialogVisible = false }) { Text(stringResource(R.string.ok)) } },
            text = { Text(stringResource(R.string.settings_saved)) }
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfSmart(ctx: Context) {
    val coroutineScope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    val climbFieldSettingsList = remember { mutableStateListOf(ClimbFieldSettings()) }
    var generalSettings by remember { mutableStateOf(GeneralSettings()) }

    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            generalSettings = settings
        }
    }


    LaunchedEffect(Unit) {
        ctx.streamClimbFieldSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                climbFieldSettingsList.clear()
                climbFieldSettingsList.addAll(settings)
            }
        }
    }

    val climbFieldSettingsDerived = remember {
        derivedStateOf { climbFieldSettingsList.toList() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            climbFieldSettingsDerived.value.forEachIndexed { index, climbFieldSettings ->
                TopAppBar(title = { Text(stringResource(R.string.climb_field_title)) })

                DropdownDoubleField(
                    stringResource(R.string.first_field),
                    climbFieldSettings.onefield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.onefield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(onefield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.onefield.iszone,
                    climbFieldSettings.onefield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.onefield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        onefield = climbFieldSettings.onefield.copy(iszone = updatedZone)
                    )
                }

                DropdownDoubleField(
                    stringResource(R.string.second_field),
                    climbFieldSettings.secondfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.secondfield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(secondfield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.secondfield.iszone,
                    climbFieldSettings.secondfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.secondfield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        secondfield = climbFieldSettings.secondfield.copy(iszone = updatedZone)
                    )
                }

                ZoneMultiSwitch(1, climbFieldSettings.isfirsthorizontal, true) { newHorizontal ->
                    climbFieldSettingsList[index] = climbFieldSettings.copy(isfirsthorizontal = newHorizontal)
                }

                DropdownDoubleField(
                    stringResource(R.string.third_field),
                    climbFieldSettings.thirdfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.thirdfield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(thirdfield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.thirdfield.iszone,
                    climbFieldSettings.thirdfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.thirdfield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        thirdfield = climbFieldSettings.thirdfield.copy(iszone = updatedZone)
                    )
                }

                DropdownDoubleField(
                    stringResource(R.string.fourth_field),
                    climbFieldSettings.fourthfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.fourthfield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(fourthfield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.fourthfield.iszone,
                    climbFieldSettings.fourthfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.fourthfield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        fourthfield = climbFieldSettings.fourthfield.copy(iszone = updatedZone)
                    )
                }

                ZoneMultiSwitch(1, climbFieldSettings.issecondhorizontal, true) { newHorizontal ->
                    climbFieldSettingsList[index] = climbFieldSettings.copy(issecondhorizontal = newHorizontal)
                }

                TopAppBar(title = { Text(stringResource(R.string.climb_field_conf), fontSize = 12.sp) }, windowInsets = WindowInsets(0.dp) )

                DropdownDoubleField(
                    stringResource(R.string.on_climber_measure),
                    climbFieldSettings.climbOnfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.climbOnfield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(climbOnfield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.climbOnfield.iszone,
                    climbFieldSettings.climbOnfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.climbOnfield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        climbOnfield = climbFieldSettings.climbOnfield.copy(iszone = updatedZone)
                    )
                }
                DropdownDoubleField(
                    stringResource(R.string.no_climber_measure),
                    climbFieldSettings.climbfield,
                    generalSettings
                ) { newAction ->
                    val updatedZone = if (newAction.kaction.zone == "none") false else climbFieldSettings.climbfield.iszone
                    val updatedNewAction = newAction.copy(iszone = updatedZone)
                    climbFieldSettingsList[index] = climbFieldSettings.copy(climbfield = updatedNewAction)
                }
                ZoneMultiSwitch(
                    0,
                    climbFieldSettings.climbfield.iszone,
                    climbFieldSettings.climbfield.kaction.zone != "none"
                ) { newZone ->
                    val updatedZone = if (climbFieldSettings.climbfield.kaction.zone == "none") false else newZone
                    climbFieldSettingsList[index] = climbFieldSettings.copy(
                        climbfield = climbFieldSettings.climbfield.copy(iszone = updatedZone)
                    )
                }
                ZoneMultiSwitch(3, climbFieldSettings.isAlwaysClimbPos, true) { newValue ->
                    climbFieldSettingsList[index] = climbFieldSettings.copy(isAlwaysClimbPos = newValue)
                }
            }

            FilledTonalButton(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                onClick = {
                    coroutineScope.launch {
                        savedDialogVisible = true
                        saveClimbFieldSettings(ctx, climbFieldSettingsList)
                    }
                }
            ) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_smart_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_smart))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfGeneral() {
    val ctx = LocalContext.current
    val coroutineScope = rememberCoroutineScope()


    var ispalettezwift by remember { mutableStateOf(true) }
    var iscenteralign by remember { mutableStateOf(FieldPosition.CENTER) }
    var iscentervertical by remember { mutableStateOf(FieldPosition.CENTER) }
    var iscenterkaroo by remember { mutableStateOf(false) }
    var isheadwindenabled by remember { mutableStateOf(false) }
    var iskpowerenabled by remember { mutableStateOf(true) }
    var iskghostenabled by remember { mutableStateOf(true) }
    var isdivider by remember { mutableStateOf(true) }
    var distanceWithDecimals by remember { mutableStateOf(false) }
    var isfilelogging by remember { mutableStateOf(false) }
    var isupdatecheck by remember { mutableStateOf(true) }
    var logTag by remember { mutableStateOf("") }
    val sendingLog by ManualLogSend.sending.collectAsState()
    val sendStatus by ManualLogSend.status.collectAsState()
    LaunchedEffect(Unit) { if (LogReporter.configured) logTag = runCatching { ctx.installId() }.getOrDefault("") }
    var bellsong by remember {mutableStateOf(KarooKey.BELL4) }

    var powerLoss by remember { mutableStateOf("2.2") }
    var rollingResistanceCoefficient by remember { mutableStateOf("0.0095") }
    var bikeMass: String by remember { mutableStateOf("14.0") }

    var savedDialogVisible by remember { mutableStateOf(false) }

    // Variables para importación/exportación
    var showBackupPicker by remember { mutableStateOf(false) }
    var backupListState by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) {
        ctx.streamGeneralSettings().collect { settings ->
            ispalettezwift = settings.ispalettezwift
            iscenteralign = settings.iscenteralign
            iscentervertical = settings.iscentervertical
            iscenterkaroo = settings.iscenterkaroo
            isheadwindenabled = settings.isheadwindenabled
            iskpowerenabled = settings.iskpowerenabled
            iskghostenabled = settings.iskghostenabled
            isdivider = settings.isdivider
            distanceWithDecimals = settings.distanceWithDecimals
            isfilelogging = settings.isfilelogging
            isupdatecheck = settings.isupdatecheck
            bellsong = settings.bellBeepKey
        }
        ctx.streamStoredPowerSettings().collect { settings ->
            powerLoss = settings.powerLoss
            rollingResistanceCoefficient = settings.rollingResistanceCoefficient
            bikeMass = settings.bikeMass
        }
    }

    // Collect in-process configApplied events so we refresh UI immediately after an import
    LaunchedEffect(Unit) {
        ImportExportManager.configApplied.collect {
            try {
                val gs = ctx.streamGeneralSettings().first()
                ispalettezwift = gs.ispalettezwift
                iscenteralign = gs.iscenteralign
                iscentervertical = gs.iscentervertical
                iscenterkaroo = gs.iscenterkaroo
                isheadwindenabled = gs.isheadwindenabled
                iskpowerenabled = gs.iskpowerenabled
                iskghostenabled = gs.iskghostenabled
                isdivider = gs.isdivider
                distanceWithDecimals = gs.distanceWithDecimals
                isfilelogging = gs.isfilelogging
                isupdatecheck = gs.isupdatecheck
                bellsong = gs.bellBeepKey

                val ps = ctx.streamStoredPowerSettings().first()
                powerLoss = ps.powerLoss
                rollingResistanceCoefficient = ps.rollingResistanceCoefficient
                bikeMass = ps.bikeMass
            } catch (e: Exception) {
                Timber.w(e, "Failed to refresh settings after import")
            }
        }
    }

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier
            .padding(5.dp)
            .verticalScroll(rememberScrollState())
            .fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {

            TopAppBar(title = { Text(stringResource(R.string.fields_alignment_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = iscenterkaroo, onCheckedChange = {
                    iscenterkaroo = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.use_default_karoo_alignment))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.horizontal_alignment_question))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .alpha(if (iscenterkaroo) 0.5f else 1f)
                        .clickable(enabled = !iscenterkaroo) {}
                ) {
                    MultiToggleButton(
                        enabled=true,
                        currentSelection=alignmentOptions.indexOf(iscenteralign),
                        toggleStates=alignmentOptions.map { it.name },
                        onToggleChange = { iscenteralign = alignmentOptions[it] })

                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.vertical_alignment_question))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .alpha(if (iscenterkaroo) 0.5f else 1f)
                        .clickable(enabled = !iscenterkaroo) {}
                ) {
                    MultiToggleButton(
                        enabled=true,
                        currentSelection=alignmentOptions.indexOf(iscentervertical),
                        toggleStates=alignmentOptions.map { it.name },
                        onToggleChange = { iscentervertical = alignmentOptions[it] }
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.use_headwind_datafield_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = isheadwindenabled, onCheckedChange = {
                    isheadwindenabled = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.enable_headwind_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.use_kpower_datafield_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = iskpowerenabled, onCheckedChange = {
                    iskpowerenabled = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.enable_kpower_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.use_kghost_datafield_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = iskghostenabled, onCheckedChange = {
                    iskghostenabled = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.enable_kghost_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.color_palette_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = ispalettezwift, onCheckedChange = {
                    ispalettezwift = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.zwift_color_palette_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.divider_enabled_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = isdivider, onCheckedChange = {
                    isdivider= it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.divider_enabled_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.distance_decimals_title)) })

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = distanceWithDecimals, onCheckedChange = {
                    distanceWithDecimals = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.distance_decimals_question))
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.bell_sound_title)) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .alpha(1f)
                        .clickable(enabled=true) {}
                ) {
                    MultiToggleButton(
                        enabled=true,
                        currentSelection=bellOptions.indexOf(bellsong),
                        toggleStates=bellOptions.map { it.label },
                        onToggleChange = { bellsong = bellOptions[it] }
                    )
                }
            }

           /* Spacer(modifier = Modifier.height(2.dp))


            TopAppBar(title = { Text("Power Settings") })


            OutlinedTextField(value = bikeMass, modifier = Modifier.fillMaxWidth(),
                onValueChange = { bikeMass = it },
                label = { Text("Bike Mass") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true
            )

            OutlinedTextField(value = rollingResistanceCoefficient, modifier = Modifier.fillMaxWidth(),
                onValueChange = { rollingResistanceCoefficient = it },
                label = { Text("Crr") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true
            )

            OutlinedTextField(value = powerLoss, modifier = Modifier.fillMaxWidth(),
                onValueChange = { powerLoss = it },
                label = { Text("Power Loss") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true
            )

*/
            Spacer(modifier = Modifier.height(16.dp))

            // Simplified Export / Import buttons: create timestamped backup and also update a 'latest' file
            // Note: use ImportExportManager.exportConfigToText to serialize with defaults included
            fun saveCurrentConfigToFixedFile() {
                coroutineScope.launch {
                    try {
                        val cfg = ImportExportManager.buildExportConfig(ctx)
                        val text = ImportExportManager.exportConfigToText(cfg)
                        // human-readable timestamp
                        val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                        val filenameTimestamp = "kcustomfield-config-$timestamp.json"
                        // write timestamped file only (no fixed 'latest' file)
                        val written = BackupStorage.writeBackupAtomic(ctx, filenameTimestamp, text, writeMeta = false)
                        if (written != null) {
                            Toast.makeText(ctx, ctx.getString(R.string.export_completed) + " -> " + written.name, Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(ctx, "Export failed", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Export error: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(modifier = Modifier.weight(1f).height(50.dp), onClick = { saveCurrentConfigToFixedFile() }) {
                    Text(stringResource(R.string.export_config))
                }
            }

            // Show only the sdcard-accessible app files path as requested
            val sdcardAccessible = "/sdcard/Android/data/${ctx.packageName}/files"
            Text(text = sdcardAccessible, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 6.dp))

            // continue with other buttons row
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(modifier = Modifier.weight(1f).height(50.dp), onClick = {
                    // show dialog with backups from BackupStorage (app external files dir)
                    val backups = BackupStorage.listBackups(ctx)
                    if (backups.isEmpty()) {
                        Toast.makeText(ctx, ctx.getString(R.string.no_backups_found), Toast.LENGTH_SHORT).show()
                    } else {
                        // show simple AlertDialog with choices; sort by filename desc (timestamp lexicographic)
                        coroutineScope.launch {
                            // Use state vars already declared
                            backupListState = backups.sortedByDescending { it.name }.map { it.name }
                            showBackupPicker = true
                        }
                    }
                }) {
                    Text(stringResource(R.string.import_from_backups))
                }
             }

            // Backup picker dialog (extracted)
             BackupPickerDialog(show = showBackupPicker, backups = backupListState, onSelect = { name ->
                coroutineScope.launch {
                    val text = BackupStorage.readBackup(ctx, name)
                    if (text != null) {
                        try {
                            val cfg = ImportExportManager.parseExportFromText(text)
                            if (cfg.payload == null) {
                                Toast.makeText(ctx, ctx.getString(R.string.invalid_backup), Toast.LENGTH_LONG).show()
                            } else {
                                // create a single preapply backup (delete previous preapply backups)
                                try {
                                    val preCfg = ImportExportManager.buildExportConfig(ctx)
                                    val preText = ImportExportManager.exportConfigToText(preCfg)
                                    val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                                    val preName = "preapply-backup-$timestamp.json"
                                    // delete any existing preapply backups and their meta files
                                    try {
                                        val existing = BackupStorage.listBackups(ctx).filter { it.name.startsWith("preapply-backup-") }
                                        for (f in existing) {
                                            try { f.delete() } catch (_: Throwable) {}
                                            try { java.io.File(f.parentFile, f.name + ".meta.json").delete() } catch (_: Throwable) {}
                                        }
                                    } catch (_: Throwable) {}
                                    BackupStorage.writeBackupAtomic(ctx, preName, preText, writeMeta = false)
                                } catch (e: Exception) {
                                    Timber.w(e, "Failed to write preapply backup")
                                }

                                // apply immediately without further confirmation
                                try {
                                    ImportExportManager.applyPayload(ctx, cfg.payload)
                                    Toast.makeText(ctx, ctx.getString(R.string.import_completed), Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "Apply error: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        } catch (e: Exception) {
                            Toast.makeText(ctx, "Error parsing backup: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        Toast.makeText(ctx, ctx.getString(R.string.invalid_backup), Toast.LENGTH_LONG).show()
                    }
                    showBackupPicker = false
                }
            }, onClose = { showBackupPicker = false })

            TopAppBar(title = { Text(stringResource(R.string.coupling_card)) })
            CouplingCard(ctx)

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.file_logging_title)) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = isfilelogging, onCheckedChange = {
                    isfilelogging = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.file_logging_question))
            }
            if (LogReporter.configured) {
                Text(stringResource(R.string.log_upload_note, logTag))
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth().height(50.dp), enabled = !sendingLog,
                    onClick = { ManualLogSend.start(ctx.applicationContext) }
                ) { Text(stringResource(R.string.send_log_button)) }
                sendStatus?.let { Text(it) }
            }

            Spacer(modifier = Modifier.height(2.dp))
            TopAppBar(title = { Text(stringResource(R.string.update_check_title)) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = isupdatecheck, onCheckedChange = { isupdatecheck = it })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.update_check_question))
            }

            Spacer(modifier = Modifier.height(16.dp))


             FilledTonalButton(modifier = Modifier
                 .fillMaxWidth()
                 .height(50.dp), onClick = {
                 val newGeneralSettings = GeneralSettings(
                     ispalettezwift = ispalettezwift,
                     iscenteralign = iscenteralign,
                     iscentervertical = iscentervertical,
                     iscenterkaroo = iscenterkaroo,
                     isheadwindenabled = isheadwindenabled,
                     iskpowerenabled = iskpowerenabled,
                     iskghostenabled = iskghostenabled,
                     isdivider = isdivider,
                     bellBeepKey = bellsong,
                     distanceWithDecimals = distanceWithDecimals,
                     isfilelogging = isfilelogging,
                     islogupload = isfilelogging && LogReporter.configured, // the notice about sending is on this screen
                     isupdatecheck = isupdatecheck
                 )

                 val newPowerSettings = powerSettings(
                     powerLoss = powerLoss,
                     rollingResistanceCoefficient = rollingResistanceCoefficient,
                     bikeMass = bikeMass
                 )
                 coroutineScope.launch {
                     savedDialogVisible = true
                     saveGeneralSettings(ctx, newGeneralSettings)
                     savePowerSettings(ctx, newPowerSettings)
                 }
             }) {
                 Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_general_desc))
                 Spacer(modifier = Modifier.width(5.dp))
                 Text(stringResource(R.string.save_general))
                 Spacer(modifier = Modifier.width(5.dp))
             }
         }
     }

     if (savedDialogVisible) {
         SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
     }
 }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfWBal(ctx: Context) {
    val coroutineScope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }

    // Inicializar con los valores por defecto centralizados en Configdata.kt
    var criticalPower by remember { mutableStateOf(DEFAULT_CP.toInt().toString()) }
    var wPrime by remember { mutableStateOf(DEFAULT_WPRIME.toInt().toString()) }

    var useUserFTPAsCP by remember { mutableStateOf(true) }
    var useVisualZones by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        ctx.streamWPrimeBalanceSettings().collect { settings ->
            criticalPower = settings.criticalPower
            wPrime = settings.wPrime
            // tauWPlus y tauWMinus se omiten ya que usamos valores predeterminados
            useUserFTPAsCP = settings.useUserFTPAsCP
            useVisualZones = settings.useVisualZones
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .padding(5.dp)
                .verticalScroll(rememberScrollState())
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TopAppBar(title = { Text(stringResource(R.string.wbal_settings_title)) })

            Text(
                stringResource(R.string.wbal_description),
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Switch para usar FTP del usuario como CP
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = useUserFTPAsCP, onCheckedChange = {
                    useUserFTPAsCP = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.use_user_ftp_as_cp))
            }

            // Campo para Critical Power (solo habilitado si no usa FTP del usuario)
            OutlinedTextField(
                value = criticalPower.toDoubleOrNull()?.toInt()?.toString() ?: "0",
                modifier = Modifier.fillMaxWidth(),
                enabled = !useUserFTPAsCP,
                onValueChange = { criticalPower = abs(it.toIntOrNull() ?: 0).toString() },
                label = { Text(stringResource(R.string.critical_power_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                supportingText = { Text(stringResource(R.string.critical_power_hint)) }
            )

            // Campo para W'
            OutlinedTextField(
                value = wPrime.toDoubleOrNull()?.toInt()?.toString() ?: "0",
                modifier = Modifier.fillMaxWidth(),
                onValueChange = { wPrime = abs(it.toIntOrNull() ?: 0).toString() },
                label = { Text(stringResource(R.string.wprime_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                supportingText = { Text(stringResource(R.string.wprime_hint)) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            TopAppBar(title = { Text(stringResource(R.string.visual_zones_title)) })

            // Switch para usar zonas visuales de colores
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = useVisualZones, onCheckedChange = {
                    useVisualZones = it
                })
                Spacer(modifier = Modifier.width(10.dp))
                Text(stringResource(R.string.use_visual_zones))
            }

            Text(
                stringResource(R.string.visual_zones_description),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))


            FilledTonalButton(modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
                onClick = {
                    val newWPrimeBalanceSettings = WPrimeBalanceSettings(
                        criticalPower = criticalPower,
                        wPrime = wPrime,
                        useUserFTPAsCP = useUserFTPAsCP,
                        useVisualZones = useVisualZones
                    )
                    coroutineScope.launch {
                        savedDialogVisible = true
                        saveWPrimeBalanceSettings(ctx, newWPrimeBalanceSettings)
                    }
                }) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_wbal_desc))
                Spacer(modifier = Modifier.width(5.dp))
                Text(stringResource(R.string.save_wbal))
                Spacer(modifier = Modifier.width(5.dp))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.wbal_settings_saved)) })
    }
}

@Composable
fun SimpleOkDialog(show: Boolean, onDismiss: () -> Unit, title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null) {
    if (!show) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        text = text,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
        }
    )
}

@Composable
fun BackupPickerDialog(show: Boolean, backups: List<String>, onSelect: (String) -> Unit, onClose: () -> Unit) {
    if (!show) return
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.select_backup)) },
        text = {
            // Use a LazyColumn to allow scrolling when there are many backups
            val maxHeight = 320.dp
            Box(modifier = Modifier.heightIn(max = maxHeight)) {
                LazyColumn {
                    items(backups) { name ->
                        Column(modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(name) }
                            .padding(8.dp)) {
                            Text(text = name)
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } }
    )
}
