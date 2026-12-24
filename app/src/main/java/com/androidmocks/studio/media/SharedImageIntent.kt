package com.androidmocks.studio.media

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri

/** Extracts one temporary, content-provider-backed image grant from Android's share/open intents. */
internal object SharedImageIntent {
    fun extract(intent: Intent?, contentResolver: ContentResolver): Uri? {
        if (intent == null) return null

        val uri = when (intent.action) {
            Intent.ACTION_SEND -> (intent.extras?.get(Intent.EXTRA_STREAM) as? Uri)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        val mimeType = intent.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
        return uri.takeIf { mimeType?.startsWith("image/", ignoreCase = true) == true }
    }
}
