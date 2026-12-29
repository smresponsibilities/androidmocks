package com.androidmocks.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** App-scoped ownership keeps cleanup alive independently of the export Activity. */
internal class StillShares(cacheDir: java.io.File) {
    private val cache = StillShareCache(cacheDir)
    private val janitor = Executors.newSingleThreadScheduledExecutor()

    fun pruneAsync() { janitor.execute(::prune) }

    private fun prune() { runCatching { cache.prune(System.currentTimeMillis()) } }

    /** Stage off the UI thread, after normal still encoding has succeeded. */
    fun prepare(format: StillFormat, bytes: ByteArray): PreparedStillShare {
        val now = System.currentTimeMillis()
        val file = cache.stage(format, bytes, now)
        janitor.schedule(Runnable(::prune), StillShareCache.TTL_MS, TimeUnit.MILLISECONDS)
        return PreparedStillShare(file, format, now,bytes.size.toLong()) { discarded ->
            janitor.execute { runCatching { cache.discard(discarded) } }
        }
    }

    companion object {
        fun chooser(context: Context, prepared: PreparedStillShare): Intent {
            check(prepared.readyForChooser(System.currentTimeMillis())) { "Sharing copy no longer available" }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.still-shares", prepared.file)
            val clip = ClipData.newRawUri("Android Mocks image", uri)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = prepared.format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return Intent.createChooser(send, null).apply {
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
