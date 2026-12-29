package com.androidmocks.app

import android.content.pm.ApplicationInfo
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Keep the action row outside the scrollable body and measure it before
 * the form consumes the height available above the keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioProjectDialog(
    title:String,
    onDismiss:(ProjectDialogExit)->Boolean,
    status:@Composable ColumnScope.()->Unit,
    form:@Composable ColumnScope.(finishTyping:()->Unit)->Unit,
    actions:@Composable FlowRowScope.(finishTyping:()->Unit,cancel:()->Unit)->Unit,
) {
    // The platform back path can dismiss the dialog too. Scope its cleanup to
    // the mounted dialog, exactly like its own Cancel, and drop it on disposal.
    val inputCleanup=remember { arrayOfNulls<()->Unit>(1) }
    val dismiss=rememberUpdatedState(onDismiss)
    val close:(ProjectDialogExit)->Unit=remember {
        { origin ->
            finishProjectDialogDismissal({ dismiss.value(origin) }) { inputCleanup[0]?.invoke() }
        }
    }
    Dialog(onDismissRequest={ close(ProjectDialogExit.BACK) },properties=DialogProperties(
        usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        // These belong to the dialog Window, not the editor Activity it covers.
        val focus=LocalFocusManager.current
        val dialogView=LocalView.current
        val finishTyping=remember(focus,dialogView) {
            {
                // Hide against this dialog's token before clearing its editable
                // focus. A late or unfocused dialog must not hide a successor's IME.
                val owner=dialogView.windowToken.takeIf { dialogView.isAttachedToWindow && dialogView.hasWindowFocus() }
                if(owner!=null) dialogView.context.getSystemService(InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(owner,0)
                focus.clearFocus(force=true)
            }
        }
        DisposableEffect(finishTyping) {
            inputCleanup[0]=finishTyping
            onDispose { inputCleanup[0]=null }
        }
        // The platform can acknowledge an injected tap without this dialog
        // receiving it. Collect only press phases in debug, without consuming
        // input or logging coordinates, text, identifiers, or other windows.
        val probe=if(dialogView.context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0)
            Modifier.pointerInput(dialogView) {
                awaitPointerEventScope {
                    while(true) {
                        val event=awaitPointerEvent(PointerEventPass.Final)
                        if(event.changes.any { it.pressed!=it.previousPressed }) {
                            val phase=if(event.changes.any { it.pressed && !it.previousPressed }) "down" else "up"
                            Log.i("AndroidMocksRecovery","dialogTouch phase=$phase focus=${dialogView.hasWindowFocus()}")
                        }
                    }
                }
            } else Modifier
        Box(Modifier.fillMaxSize().then(probe).windowInsetsPadding(WindowInsets.safeDrawing),contentAlignment=Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(close) {
                detectTapGestures { close(ProjectDialogExit.BACKDROP) }
            })
            Surface(
                modifier=Modifier.padding(horizontal=12.dp,vertical=8.dp)
                    .widthIn(max=480.dp).fillMaxWidth().heightIn(max=580.dp)
                    .semantics { paneTitle=title },
                shape=MaterialTheme.shapes.large,
                tonalElevation=6.dp,
            ) {
                Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    // A Column measures unweighted children before the weighted
                    // body. Let title, status and form share that body so name
                    // hints or other copy cannot clip Cancel into the IME area.
                    Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(title,style=MaterialTheme.typography.titleLarge)
                        status()
                        form(finishTyping)
                    }
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.End)) {
                        actions(finishTyping) { close(ProjectDialogExit.CANCEL_BUTTON) }
                    }
                }
            }
        }
    }
}
