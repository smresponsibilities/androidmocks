package com.androidmocks.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.androidmocks.model.Scene
import com.androidmocks.model.StudioLookPreset

internal fun studioLookTag(preset:StudioLookPreset)="studio-look-${preset.name.lowercase(java.util.Locale.ROOT)}"

private val StudioLookPreset.label: Int get() = when (this) {
    StudioLookPreset.CLASSIC -> R.string.studio_look_classic
    StudioLookPreset.PAPER -> R.string.studio_look_paper
    StudioLookPreset.AMBER -> R.string.studio_look_amber
    StudioLookPreset.NIGHT -> R.string.studio_look_night
}

private val StudioLookPreset.detail: Int get() = when (this) {
    StudioLookPreset.CLASSIC -> R.string.studio_look_classic_detail
    StudioLookPreset.PAPER -> R.string.studio_look_paper_detail
    StudioLookPreset.AMBER -> R.string.studio_look_amber_detail
    StudioLookPreset.NIGHT -> R.string.studio_look_night_detail
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun StudioLookPicker(
    scene: Scene,
    enabled: Boolean,
    transparent: Boolean,
    choose: (StudioLookPreset) -> Unit,
) {
    val selected = StudioLookPreset.forScene(scene)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.studio_looks), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.studio_looks_help), style = MaterialTheme.typography.bodySmall)
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioLookPreset.entries.forEach { preset ->
                FilterChip(
                    selected = selected == preset,
                    enabled = enabled,
                    onClick = { choose(preset) },
                    modifier = Modifier.heightIn(min = 48.dp).studioActionId(studioLookTag(preset)),
                    label = { Text(stringResource(preset.label)) },
                    leadingIcon = { LookSwatch(preset) },
                )
            }
        }
        Text(
            text = stringResource(R.string.studio_look_current,
                stringResource(selected?.label ?: R.string.studio_look_custom)),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium,
        )
        if (selected != null) Text(stringResource(selected.detail), style = MaterialTheme.typography.bodySmall)
        if (transparent) Text(stringResource(R.string.studio_look_transparent_note),
            style = MaterialTheme.typography.bodySmall)
    }
}

/** Color cues for the existing backdrop and finish, not a rendered export preview. */
@Composable private fun LookSwatch(preset: StudioLookPreset) {
    val backdrop = preset.background
    val tone = Color(backdrop.red, backdrop.green, backdrop.blue, colorSpace = ColorSpaces.LinearSrgb)
        .convert(ColorSpaces.Srgb)
    val finish = Color(0xff000000.toInt() or preset.finish.swatch)
    val outline = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f)
    Canvas(Modifier.size(20.dp)) {
        if (backdrop.gradient) drawCircle(Brush.verticalGradient(listOf(tone, tone.copy(alpha = .4f))))
        else drawCircle(tone)
        drawCircle(outline, style = Stroke(width = 1.dp.toPx()))
        drawCircle(finish, radius = size.minDimension * .19f,
            center = Offset(size.width * .58f, size.height * .52f))
        drawCircle(outline, radius = size.minDimension * .19f,
            center = Offset(size.width * .58f, size.height * .52f), style = Stroke(width = 1.dp.toPx()))
    }
}
