package com.androidmocks.app

import android.app.Application
import android.os.Build

/** One process-scoped project I/O owner; no static Context reference. */
class StudioApplication : Application() {
    internal val projectStore: ProjectStore by lazy { ProjectStore(this) }
    override fun onCreate() {
        super.onCreate()
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) {
            Thread({ recoverGallery() },"StudioGalleryRecovery").start()
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun recoverGallery() {
        GalleryPublicationJournal.recover(this)
    }
}
