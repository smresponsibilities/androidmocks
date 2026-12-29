package com.androidmocks.app

import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

internal class SaveCopyImeRequest {
    enum class Decision { WAIT, DONE, SHOW }

    private var startedAt:Long?=null
    private var servedAt:Long?=null
    private var finished=false

    fun nextFrame(
        frameTime:Long,
        ownsFocusedField:Boolean,
        inputServed:Boolean,
        imeVisible:Boolean,
    ):Decision {
        if(finished) return Decision.DONE
        val started=startedAt ?: frameTime.also { startedAt=it }
        if(!ownsFocusedField || imeVisible || frameTime-started>=2_000_000_000L) {
            finished=true
            return Decision.DONE
        }
        if(!inputServed) {
            servedAt=null
            return Decision.WAIT
        }
        val served=servedAt ?: frameTime.also { servedAt=it }
        if(frameTime-served<1_000_000_000L) return Decision.WAIT
        finished=true
        return Decision.SHOW
    }
}

/**
 * Keep the TextField's normal keyboard request. If a focused Save copy editor
 * is connected but the native keyboard has not appeared, give its own Window
 * one additional supported IME request, never a forced show or global toggle.
 */
@Composable
internal fun Modifier.saveCopyNameIme(enabled:Boolean):Modifier {
    val editorView=LocalView.current
    var fieldFocused by remember(editorView) { mutableStateOf(false) }
    LaunchedEffect(editorView,enabled,fieldFocused) {
        if(!enabled || !fieldFocused) return@LaunchedEffect
        val dialog=generateSequence(editorView.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window ?: return@LaunchedEffect
        val token=editorView.windowToken ?: return@LaunchedEffect
        val input=editorView.context.getSystemService(InputMethodManager::class.java) ?: return@LaunchedEffect
        val type=WindowInsetsCompat.Type.ime()
        val request=SaveCopyImeRequest()
        fun ownsFocusedField()=fieldFocused && editorView.isAttachedToWindow && editorView.hasWindowFocus() &&
            editorView.windowToken===token && editorView.rootView===dialog.decorView
        while(true) {
            val time=withFrameNanos { it }
            val insets=ViewCompat.getRootWindowInsets(editorView)
            val owns=ownsFocusedField()
            when(request.nextFrame(time,owns,owns && insets!=null && input.isActive(editorView),
                insets?.isVisible(type)==true)) {
                SaveCopyImeRequest.Decision.WAIT -> continue
                SaveCopyImeRequest.Decision.DONE -> break
                SaveCopyImeRequest.Decision.SHOW -> {
                    if(ownsFocusedField() && input.isActive(editorView) &&
                        ViewCompat.getRootWindowInsets(editorView)?.isVisible(type)==false)
                        WindowCompat.getInsetsController(dialog,editorView).show(type)
                    break
                }
            }
        }
    }
    return this.onFocusChanged { fieldFocused=it.isFocused }
}
