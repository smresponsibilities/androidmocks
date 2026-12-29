package com.androidmocks.app

import android.app.Application

/** One process-scoped project I/O owner; no static Context reference. */
class StudioApplication : Application() {
    internal val stillShares: StillShares by lazy { StillShares(cacheDir) }
    internal val galleryStillCheckpoint: GalleryStillCheckpoint by lazy { GalleryStillCheckpoint(noBackupFilesDir) }
    override fun onCreate() {
        super.onCreate()
        stillShares.pruneAsync()
    }
    internal val projectStore: ProjectStore by lazy { ProjectStore(this) }
}
