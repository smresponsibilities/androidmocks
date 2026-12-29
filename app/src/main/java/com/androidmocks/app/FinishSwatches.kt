package com.androidmocks.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.StudioFinish

@Composable internal fun FinishSwatches(selected: StudioFinish, choose: (StudioFinish) -> Unit) {
    val labels = listOf(R.string.finish_titanium,R.string.finish_obsidian,R.string.finish_silver,R.string.finish_slate,R.string.finish_sand)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        StudioFinish.entries.forEachIndexed { index, finish ->
            FilterChip(selected==finish,onClick={choose(finish)},modifier=Modifier.heightIn(min=48.dp),
                label={ Text(stringResource(labels[index])) },leadingIcon={
                    Box(Modifier.size(22.dp).background(Color(0xFF000000L or finish.swatch.toLong()),CircleShape) )
                })
        }
    }
}
