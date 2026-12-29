package com.androidmocks.app

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A non-floating dialog receives real IME insets on older Android too.
 * The form scrolls, but its confirmation and the saved-copy receipt may not. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioProjectDialog(
    title:String,
    onDismiss:()->Unit,
    status:@Composable ColumnScope.()->Unit,
    form:@Composable ColumnScope.(finishTyping:()->Unit)->Unit,
    actions:@Composable FlowRowScope.(finishTyping:()->Unit)->Unit,
) {
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(
        usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        // These belong to the dialog Window, not the editor Activity it covers.
        val focus=LocalFocusManager.current
        val keyboard=LocalSoftwareKeyboardController.current
        val finishTyping=remember(focus,keyboard) {
            { focus.clearFocus(); keyboard?.hide(); Unit }
        }
        val dismiss=rememberUpdatedState(onDismiss)
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),contentAlignment=Alignment.Center) {
            // Dismissal lets the dialog window retire its own input connection.
            // A late explicit hide from a cancelled form must not affect its successor.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { dismiss.value() }
            })
            Surface(
                modifier=Modifier.padding(horizontal=12.dp,vertical=8.dp)
                    .widthIn(max=480.dp).fillMaxWidth().heightIn(max=580.dp)
                    .semantics { paneTitle=title },
                shape=MaterialTheme.shapes.large,
                tonalElevation=6.dp,
            ) {
                Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(title,style=MaterialTheme.typography.titleLarge)
                    Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(6.dp)) { form(finishTyping) }
                    status()
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.End)) {
                        actions(finishTyping)
                    }
                }
            }
        }
    }
}
