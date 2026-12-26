package com.androidmocks.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal sealed interface PrivateCleanupUi {
    class Checking: PrivateCleanupUi
    data class Review(val plan: ProjectStorage.CleanupPlan): PrivateCleanupUi
    class Removing: PrivateCleanupUi
    data class Done(val result: ProjectStorage.CleanupResult): PrivateCleanupUi
    data object Failed: PrivateCleanupUi
}

@Composable internal fun PrivateCleanupDialog(state: PrivateCleanupUi,close:()->Unit,apply:(PrivateCleanupUi.Review)->Unit) {
    val context=LocalContext.current
    val dismissible=state !is PrivateCleanupUi.Removing
    val canRemove=state is PrivateCleanupUi.Review && !state.plan.blocked && state.plan.count>0
    AlertDialog(onDismissRequest={ if(dismissible) close() },
        title={Text(stringResource(R.string.project_storage_review))},
        text={Column(Modifier.semantics { liveRegion=LiveRegionMode.Polite },verticalArrangement=Arrangement.spacedBy(10.dp)) {
            when (state) {
                is PrivateCleanupUi.Checking -> { CircularProgressIndicator();Text(stringResource(R.string.project_storage_checking)) }
                is PrivateCleanupUi.Review -> when {
                    state.plan.blocked -> Text(stringResource(R.string.project_storage_blocked))
                    state.plan.count==0 -> Text(stringResource(R.string.project_storage_none))
                    else -> {
                        Text(pluralStringResource(R.plurals.project_storage_count,state.plan.count,state.plan.count,
                            Formatter.formatShortFileSize(context,state.plan.bytes)))
                        Text(stringResource(R.string.project_storage_confirm_note))
                    }
                }
                is PrivateCleanupUi.Removing -> { CircularProgressIndicator();Text(stringResource(R.string.project_storage_removing)) }
                is PrivateCleanupUi.Done -> if(state.result.blocked) Text(stringResource(R.string.project_storage_blocked)) else {
                    if(state.result.removed>0) Text(pluralStringResource(R.plurals.project_storage_removed,state.result.removed,
                        state.result.removed,Formatter.formatShortFileSize(context,state.result.bytes)))
                    if(state.result.kept>0) Text(stringResource(R.string.project_storage_kept))
                }
                PrivateCleanupUi.Failed -> Text(stringResource(R.string.project_storage_failed))
            }
        }},confirmButton={if (canRemove && state is PrivateCleanupUi.Review) {
            TextButton(onClick={apply(state)},modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.project_storage_remove)) }
        }},dismissButton={TextButton(onClick=close,enabled=dismissible,modifier=Modifier.heightIn(min=48.dp)) {
            Text(stringResource(if(canRemove || state is PrivateCleanupUi.Checking) android.R.string.cancel else R.string.project_storage_close))
        }})
}
