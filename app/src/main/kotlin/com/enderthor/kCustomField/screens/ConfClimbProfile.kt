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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val blockChoices = listOf(100, 200)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClimbProfileCard(ctx: Context, index: Int) {
    val scope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    // Null until read: saving before that would store the defaults, and headwind would look disabled.
    var loaded by remember { mutableStateOf<ClimbProfileSettings?>(null) }
    var loadedGeneral by remember { mutableStateOf<GeneralSettings?>(null) }

    LaunchedEffect(Unit) { padClimbProfileSettings(ctx.streamClimbProfileSettings().first()).getOrNull(index).let { loaded = it ?: ClimbProfileSettings(index) } }
    LaunchedEffect(Unit) { ctx.streamGeneralSettings().collect { loadedGeneral = it } }
    val c = loaded ?: return
    val general = loadedGeneral ?: return
    // HEADWIND resets to SPEED when disabled (a headwind cell is broken without the extension), like DropdownDoubleField.
    LaunchedEffect(general.isheadwindenabled, c.strip) {
        if (!general.isheadwindenabled && KarooAction.HEADWIND.name in c.strip)
            loaded = c.copy(strip = c.strip.map { if (it == KarooAction.HEADWIND.name) KarooAction.SPEED.name else it })
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.climb_profile_block))
        MultiToggleButton(
            enabled = true,
            currentSelection = blockChoices.indexOf(c.blockMeters).coerceAtLeast(0),
            toggleStates = blockChoices.map { "$it m" },
            onToggleChange = { loaded = c.copy(blockMeters = blockChoices[it]) }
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
                loaded = c.copy(strip = actions.mapIndexed { i, a -> if (i == si) picked.name else a.name })
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = c.stripZones, onCheckedChange = { loaded = c.copy(stripZones = it) })
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.climb_profile_strip_zones))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = c.showRouteOffClimb,
                onCheckedChange = { loaded = c.copy(showRouteOffClimb = it) }
            )
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.climb_profile_show_route))
        }
        Text(stringResource(R.string.climb_profile_help))

        FilledTonalButton(
            modifier = Modifier.fillMaxWidth().height(50.dp),
            onClick = {
                scope.launch {
                    savedDialogVisible = true
                    val cur = padClimbProfileSettings(ctx.streamClimbProfileSettings().first())
                    saveClimbProfileSettings(ctx, cur.mapIndexed { i, o -> (if (i == index) c else o).sanitized() })
                }
            }
        ) {
            Icon(Icons.Default.Done, contentDescription = stringResource(R.string.save_custom_desc))
            Spacer(Modifier.width(5.dp))
            Text(stringResource(R.string.save_custom))
        }
    }

    if (savedDialogVisible) {
        SimpleOkDialog(show = true, onDismiss = { savedDialogVisible = false }, text = { Text(stringResource(R.string.settings_saved)) })
    }
}
