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
import androidx.compose.ui.unit.dp
import com.enderthor.kCustomField.R
import com.enderthor.kCustomField.datatype.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.enderthor.kCustomField.extensions.*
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
    "powerhr-one" -> R.string.powerhr_field
    "speed-one" -> R.string.speed_field
    "speeddistance-one" -> R.string.speeddistance_field
    "gears-one" -> R.string.gears_field
    else -> R.string.custom_climb1
}

internal fun carouselTitleRes(ci: Int): Int = if (ci == 0) R.string.carousel_one else R.string.carousel_two

private val carouselOffTime = RollingTime("ZERO", "0", 0L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarouselCard(ctx: Context, index: Int) {
    val scope = rememberCoroutineScope()
    var savedDialogVisible by remember { mutableStateOf(false) }
    // Null until read: saving before that would store the defaults.
    var loaded by remember { mutableStateOf<CarouselSettings?>(null) }

    LaunchedEffect(Unit) {
        val settings = ctx.streamCarouselSettings().first()
        loaded = (settings.getOrNull(index) ?: CarouselSettings(index)).let { it.copy(views = filterCarouselViews(it.views)) }
    }

    var sources by remember { mutableStateOf(CarouselSources()) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        sources = CarouselSources(
            double = ctx.streamDoubleFieldSettings().first(),
            triple = ctx.streamTripleFieldSettings().first(),
            sextuple = ctx.streamSextupleFieldSettings().first(),
            rolling = ctx.streamOneFieldSettings().first(),
            climb = ctx.streamClimbFieldSettings().first(),
            climbProfile = ctx.streamClimbProfileSettings().first(),
            powerHr = ctx.streamPowerHrSettings().first(),
        )
    }

    val c = loaded ?: return
    val offLabel = stringResource(R.string.carousel_auto_off)
    val timeChoices = listOf(carouselOffTime) + defaultRollingTimes

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The first view sets the carousel's size; the picker only offers views of that size.
        val large = c.views.firstOrNull()?.let(::carouselViewIsLarge)
        if (large != null) Text(stringResource(if (large) R.string.carousel_size_large else R.string.carousel_size_small), style = MaterialTheme.typography.titleSmall)
        if (carouselMixesSizes(c.views)) Text(stringResource(R.string.carousel_mixed_warning), color = MaterialTheme.colorScheme.error)
        c.views.forEachIndexed { i, id ->
            ViewTile(i + 1, stringResource(carouselViewLabel(id)), carouselViewMetrics(id, sources), MaterialTheme.colorScheme.primaryContainer) {
                IconButton(onClick = { loaded = c.copy(views = c.views - id) }) { Icon(Icons.Default.Close, stringResource(R.string.carousel_remove_view)) }
            }
        }
        if (c.views.isEmpty()) Text(stringResource(R.string.carousel_no_views))
        if (c.views.size < CAROUSEL_MAX_VIEWS) {
            OutlinedButton(modifier = Modifier.fillMaxWidth().height(48.dp), onClick = { picking = true }) {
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
            onToggleChange = { loaded = c.copy(autoTime = timeChoices[it]) }
        )
        if (c.autoTime.time > 0L) Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = c.isextratime, onCheckedChange = { loaded = c.copy(isextratime = it) })
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.carousel_extra_time))
        }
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

    if (picking) {
        val large = c.views.firstOrNull()?.let(::carouselViewIsLarge)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.carousel_add_view)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CAROUSEL_GROUPS.forEach { (group, ids) ->
                        item(key = "h$group") { Text(stringResource(group), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp)) }
                        items(ids, key = { it }) { id ->
                            val added = id in c.views
                            val otherSize = large != null && carouselViewIsLarge(id) != large
                            ViewTile(
                                null, stringResource(carouselViewLabel(id)), carouselViewMetrics(id, sources),
                                if (added) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                onClick = if (added || otherSize) null else ({ loaded = c.copy(views = c.views + id); picking = false }),
                                dimmed = otherSize, note = if (otherSize) stringResource(R.string.carousel_other_size) else null
                            ) { if (added) Icon(Icons.Default.Check, null, Modifier.padding(12.dp)) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } }
        )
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
    R.string.carousel_group_graphic to listOf(
        "climb-one", "climbprofile-one", "power-one", "hr-one", "powerhr-one", "speed-one", "speeddistance-one", "gears-one",
    ),
)

/** One view: optional position badge, its name, and the metrics it shows. No metric icons: some are not vector/raster and crash painterResource. */
@Composable
private fun ViewTile(
    pos: Int?, title: String, metrics: List<KarooAction>, color: Color, onClick: (() -> Unit)? = null,
    dimmed: Boolean = false, note: String? = null, trailing: @Composable () -> Unit,
) {
    val mod = Modifier.fillMaxWidth().alpha(if (dimmed) 0.4f else 1f).let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Card(modifier = mod, colors = CardDefaults.cardColors(containerColor = color)) {
        Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pos != null) {
                Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$pos", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(metrics.joinToString(" · ") { it.label }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (note != null) Text(note, style = MaterialTheme.typography.labelSmall)
            }
            trailing()
        }
    }
}
