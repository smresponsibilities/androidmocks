package com.androidmocks.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.androidmocks.model.PoseShelf

/** A separate, project-scoped library: a bookmark never silently becomes a motion keyframe. */
@Composable internal fun SavedPosePanel(shelf: PoseShelf, enabled: Boolean, save: (String)->Unit,
    recall: (String)->Unit, remove: (String)->Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    OutlinedButton(onClick={ open=true },enabled=enabled,modifier=Modifier.heightIn(min=48.dp)) {
        Text(stringResource(R.string.pose_library,shelf.entries.size,PoseShelf.LIMIT))
    }
    if (!open) return
    fun close() { open=false; name=""; removing=null }
    AlertDialog(onDismissRequest={ close() },title={ Text(stringResource(R.string.pose_library_title)) },
        text={
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.pose_library_help))
                if(shelf.entries.size < PoseShelf.LIMIT) {
                    OutlinedTextField(value=name,onValueChange={ if(it.length <= PoseShelf.NAME_LIMIT*4) name=it },
                        singleLine=true,label={ Text(stringResource(R.string.pose_library_name)) })
                    Button(onClick={ save(name); name="" },enabled=enabled && shelf.canSave(name),
                        modifier=Modifier.heightIn(min=48.dp)) { Text(stringResource(R.string.pose_library_save)) }
                    if(name.isNotBlank() && !shelf.canSave(name)) Text(stringResource(R.string.pose_library_invalid))
                } else Text(stringResource(R.string.pose_library_full))
                shelf.entries.forEach { pose ->
                    Column {
                        TextButton(onClick={ recall(pose.name); close() },enabled=enabled,modifier=Modifier.heightIn(min=48.dp)) {
                            Text(stringResource(R.string.pose_library_apply,pose.name))
                        }
                        if(removing == pose.name) {
                            TextButton(onClick={ remove(pose.name); removing=null },enabled=enabled) {
                                Text(stringResource(R.string.pose_library_confirm_remove,pose.name))
                            }
                            TextButton(onClick={ removing=null }) { Text(stringResource(android.R.string.cancel)) }
                        } else TextButton(onClick={ removing=pose.name },enabled=enabled) {
                            Text(stringResource(R.string.pose_library_remove,pose.name))
                        }
                    }
                }
            }
        },confirmButton={ TextButton(onClick={ close() }) { Text(stringResource(android.R.string.ok)) } })
}
