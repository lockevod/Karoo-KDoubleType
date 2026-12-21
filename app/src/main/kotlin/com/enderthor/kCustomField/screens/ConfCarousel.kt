package com.enderthor.kCustomField.screens

import android.content.Context
import androidx.annotation.StringRes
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.datatype.*
import com.enderthor.kCustomField.extensions.saveCarouselSettings
import com.enderthor.kCustomField.extensions.streamCarouselSettings
import kotlinx.coroutines.flow.first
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
    "power-one" -> R.string.power_field
    "hr-one" -> R.string.hr_field
    else -> R.string.custom_climb1
}

internal fun carouselTitleRes(ci: Int): Int = if (ci == 0) R.string.carousel_one else R.string.carousel_two

private val carouselOffTime = RollingTime("ZERO", "0", 0L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarouselCard(ctx: Context, index: Int) {
    val scope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    var c by remember { mutableStateOf(CarouselSettings(index)) }

    LaunchedEffect(Unit) {
        val settings = ctx.streamCarouselSettings().first()
        settings.getOrNull(index)?.let { c = it.copy(views = filterCarouselViews(it.views)) }
    }

    val offLabel = stringResource(R.string.carousel_auto_off)
    val timeChoices = listOf(carouselOffTime) + defaultRollingTimes

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Tap order = carousel order; tap a selected field again to remove it.
        fun toggle(id: String) {
            c = c.copy(views = if (id in c.views) c.views - id else if (c.views.size < CAROUSEL_MAX_VIEWS) c.views + id else c.views)
        }
        Text(stringResource(R.string.carousel_pick_help))
        CAROUSEL_GROUPS.forEach { (label, ids) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(label), modifier = Modifier.weight(1.3f))
                ids.forEachIndexed { i, id -> ViewButton("${i + 1}", id, c.views, Modifier.weight(1f)) { toggle(id) } }
            }
        }
        CAROUSEL_SINGLES.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { id -> ViewButton(stringResource(carouselViewLabel(id)), id, c.views, Modifier.weight(1f)) { toggle(id) } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                c.views.mapIndexed { i, id -> "${i + 1}. ${stringResource(carouselViewLabel(id))}" }.joinToString("\n")
                    .ifEmpty { stringResource(R.string.carousel_no_views) },
                modifier = Modifier.weight(1f)
            )
            if (c.views.isNotEmpty()) TextButton(onClick = { c = c.copy(views = emptyList()) }) { Text(stringResource(R.string.carousel_clear)) }
        }

        Text(stringResource(R.string.carousel_auto_label))
        MultiToggleButton(
            enabled = true,
            currentSelection = timeChoices.indexOfFirst { it.time == c.autoTime.time }.coerceAtLeast(0),
            toggleStates = timeChoices.map { if (it.time == 0L) offLabel else it.name },
            onToggleChange = { c = c.copy(autoTime = timeChoices[it]) }
        )
        Text(stringResource(R.string.carousel_help))

        FilledTonalButton(
            modifier = Modifier.fillMaxWidth().height(50.dp),
            onClick = {
                scope.launch {
                    savedDialogVisible = true
                    // Merge into the stored list: the other carousel's card saves independently.
                    val cur = ctx.streamCarouselSettings().first()
                    val all = List(CarouselState.CAROUSEL_COUNT) { i -> if (i == index) c else cur.getOrNull(i) ?: CarouselSettings(index = i) }
                    saveCarouselSettings(ctx, all)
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

private val CAROUSEL_GROUPS = listOf(
    R.string.carousel_group_double to listOf("custom-one", "custom-two", "custom-three"),
    R.string.carousel_group_vertical to listOf("vertical-one", "vertical-two", "vertical-three"),
    R.string.carousel_group_triple to listOf("triple-one", "triple-two", "triple-three"),
    R.string.carousel_group_sextuple to listOf("sextuple-one", "sextuple-two", "sextuple-three"),
    R.string.carousel_group_rolling to listOf("rolling-one", "rolling-two", "rolling-three"),
)
private val CAROUSEL_SINGLES = listOf("climb-one", "climbprofile-one", "power-one", "hr-one")

/** Selected: filled, with its position in the carousel. Full carousel: unselected buttons are disabled. */
@Composable
private fun ViewButton(label: String, id: String, views: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val pos = views.indexOf(id)
    val m = modifier.heightIn(min = 48.dp)
    if (pos >= 0) Button(onClick = onClick, modifier = m, contentPadding = PaddingValues(4.dp)) {
        Text("$label  #${pos + 1}", maxLines = 2, textAlign = TextAlign.Center)
    } else OutlinedButton(onClick = onClick, enabled = views.size < CAROUSEL_MAX_VIEWS, modifier = m, contentPadding = PaddingValues(4.dp)) {
        Text(label, maxLines = 2, textAlign = TextAlign.Center)
    }
}
