package com.androidmocks.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import java.util.concurrent.Executors

/** Retained across configuration changes, never retains Activity/Surface/Engine. */
internal class StillExportRetainer {
    val session = StillExportSession()
    val worker = Executors.newSingleThreadExecutor()
    var revision by mutableIntStateOf(0)
        private set
    var message by mutableIntStateOf(0)
    fun changed() { revision++ }
    fun finish(token: Long, message: Int) {
        if(session.finish(token)) { this.message=message; changed() }
    }
    fun dispose() {
        session.finish(session.generation)
        worker.shutdown()
    }
}
