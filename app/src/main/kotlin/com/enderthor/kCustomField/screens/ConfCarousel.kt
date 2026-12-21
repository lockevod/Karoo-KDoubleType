package com.enderthor.kCustomField.screens

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.datatype.*
import com.enderthor.kCustomField.extensions.saveCarouselSettings
import com.enderthor.kCustomField.extensions.streamCarouselSettings
import kotlinx.coroutines.launch

@StringRes
internal fun carouselViewLabel(id: String): Int = when (id) {
    "custom-one" -> R.string.custom_double1
    "custom-two" -> R.string.custom_double2
    "custom-three" -> R.string.custom_double3
    "vertical-one" -> R.string.custom_vertical_double1
    "vertical-two" -> R.string.custom_vertical_double2
    "vertical-three" -> R.string.custom_vertical_double3
    "sextuple-one" -> R.string.custom_sextuple1
    "sextuple-two" -> R.string.custom_sextuple2
    "sextuple-three" -> R.string.custom_sextuple3
    "triple-one" -> R.string.custom_triple1
    "triple-two" -> R.string.custom_triple2
    "triple-three" -> R.string.custom_triple3
    "rolling-one" -> R.string.custom_rolling1
    "rolling-two" -> R.string.custom_rolling2
    "rolling-three" -> R.string.custom_rolling3
    "climbprofile-one" -> R.string.climb_profile_one
    "climbprofile-two" -> R.string.climb_profile_two
    "power-one" -> R.string.power_field
    "hr-one" -> R.string.hr_field
    else -> R.string.custom_climb1
}

internal fun carouselTitleRes(ci: Int): Int = if (ci == 0) R.string.carousel_one else R.string.carousel_two

private val carouselOffTime = RollingTime("ZERO", "0", 0L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfCarousel(ctx: Context) {
    val scope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    val list = remember { mutableStateListOf(CarouselSettings(0), CarouselSettings(1)) }

    LaunchedEffect(Unit) {
        ctx.streamCarouselSettings().collect { settings ->
            if (settings.isNotEmpty()) {
                list.clear()
                list.addAll(List(CarouselState.CAROUSEL_COUNT) { i ->
                    (settings.getOrNull(i) ?: CarouselSettings(index = i)).let { it.copy(views = filterCarouselViews(it.views)) }
                })
            }
        }
    }

    val offLabel = stringResource(R.string.carousel_auto_off)
    val timeChoices = listOf(carouselOffTime) + defaultRollingTimes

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
            list.toList().forEachIndexed { ci, c ->
                TopAppBar(title = { Text(stringResource(carouselTitleRes(ci))) })

                c.views.forEachIndexed { vi, id ->
                  key(vi, id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        var open by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(
                            expanded = open,
                            onExpandedChange = { open = it },
                            modifier = Modifier.weight(1f)
                        ) {
                            OutlinedTextField(
                                value = stringResource(carouselViewLabel(id)),
                                onValueChange = {},
                                readOnly = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                                modifier = Modifier.menuAnchor().fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                CAROUSEL_ALLOWED_VIEWS.forEach { opt ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(carouselViewLabel(opt))) },
                                        onClick = {
                                            list[ci] = c.copy(views = c.views.toMutableList().also { it[vi] = opt })
                                            open = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(
                            enabled = vi > 0,
                            onClick = { list[ci] = c.copy(views = c.views.swap(vi, vi - 1)) }
                        ) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.carousel_move_up)) }
                        IconButton(
                            enabled = vi < c.views.lastIndex,
                            onClick = { list[ci] = c.copy(views = c.views.swap(vi, vi + 1)) }
                        ) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.carousel_move_down)) }
                        IconButton(
                            onClick = { list[ci] = c.copy(views = c.views.filterIndexed { i, _ -> i != vi }) }
                        ) { Icon(Icons.Default.Close, stringResource(R.string.carousel_remove_view)) }
                    }
                  }
                }

                if (c.views.size < CAROUSEL_MAX_VIEWS) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        onClick = {
                            val next = CAROUSEL_ALLOWED_VIEWS.firstOrNull { it !in c.views } ?: CAROUSEL_ALLOWED_VIEWS.first()
                            list[ci] = c.copy(views = c.views + next)
                        }
                    ) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.carousel_add_view))
                    }
                }

                Text(stringResource(R.string.carousel_auto_label))
                MultiToggleButton(
                    enabled = true,
                    currentSelection = timeChoices.indexOfFirst { it.time == c.autoTime.time }.coerceAtLeast(0),
                    toggleStates = timeChoices.map { if (it.time == 0L) offLabel else it.name },
                    onToggleChange = { list[ci] = c.copy(autoTime = timeChoices[it]) }
                )
                Text(stringResource(R.string.carousel_help))
            }

            FilledTonalButton(
                modifier = Modifier.fillMaxWidth().height(50.dp),
                onClick = {
                    scope.launch {
                        savedDialogVisible = true
                        saveCarouselSettings(ctx, list.toList())
                    }
                }
            ) {
                Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.save_custom))
            }
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}

private fun List<String>.swap(a: Int, b: Int): List<String> =
    toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }
