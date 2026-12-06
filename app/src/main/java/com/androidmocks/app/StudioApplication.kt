package com.androidmocks.app

import android.app.Application

/** One process-scoped project I/O owner; no static Context reference. */
class StudioApplication : Application() {
    internal val projectStore: ProjectStore by lazy { ProjectStore(this) }
}
