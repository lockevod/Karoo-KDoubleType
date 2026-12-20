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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.datatype.*
import com.enderthor.kCustomField.extensions.saveClimbProfileSettings
import com.enderthor.kCustomField.extensions.streamClimbProfileSettings
import com.enderthor.kCustomField.extensions.streamGeneralSettings
import kotlinx.coroutines.launch

private val blockChoices = listOf(100, 200)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfClimbProfile(ctx: Context) {
    val scope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    val list = remember { mutableStateListOf(ClimbProfileSettings(0), ClimbProfileSettings(1)) }
    var general by remember { mutableStateOf(GeneralSettings()) }

    LaunchedEffect(Unit) {
        ctx.streamClimbProfileSettings().collect { settings ->
            list.clear()
            list.addAll(padClimbProfileSettings(settings))
        }
    }
    LaunchedEffect(Unit) { ctx.streamGeneralSettings().collect { general = it } }
    // HEADWIND resets to SPEED when disabled (a headwind cell is broken without the extension), like DropdownDoubleField.
    val strips = list.map { it.strip }
    LaunchedEffect(general.isheadwindenabled, strips) {
        if (!general.isheadwindenabled) list.forEachIndexed { i, c ->
            if (KarooAction.HEADWIND.name in c.strip)
                list[i] = c.copy(strip = c.strip.map { if (it == KarooAction.HEADWIND.name) KarooAction.SPEED.name else it })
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
            list.toList().forEachIndexed { ci, c ->
                TopAppBar(title = { Text(stringResource(if (ci == 0) R.string.climb_profile_one else R.string.climb_profile_two)) })

                Text(stringResource(R.string.climb_profile_block))
                MultiToggleButton(
                    enabled = true,
                    currentSelection = blockChoices.indexOf(c.blockMeters).coerceAtLeast(0),
                    toggleStates = blockChoices.map { "$it m" },
                    onToggleChange = { list[ci] = c.copy(blockMeters = blockChoices[it]) }
                )

                val actions = c.stripActions()
                actions.forEachIndexed { si, action ->
                    val options = karooActionOptions(general, action)
                    KarooKeyDropdown(
                        enabled = true,
                        remotekey = stringResource(R.string.climb_profile_metric, si + 1),
                        options = options,
                        selectedOption = options.first { it.id == action.action }
                    ) { sel ->
                        val picked = KarooAction.entries.firstOrNull { it.action == sel.id } ?: return@KarooKeyDropdown
                        list[ci] = c.copy(strip = actions.mapIndexed { i, a -> if (i == si) picked.name else a.name })
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = c.showRouteOffClimb,
                        onCheckedChange = { list[ci] = c.copy(showRouteOffClimb = it) }
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.climb_profile_show_route))
                }
                Text(stringResource(R.string.climb_profile_help))
            }

            FilledTonalButton(
                modifier = Modifier.fillMaxWidth().height(50.dp),
                onClick = {
                    scope.launch {
                        savedDialogVisible = true
                        saveClimbProfileSettings(ctx, list.toList().map { it.sanitized() })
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
