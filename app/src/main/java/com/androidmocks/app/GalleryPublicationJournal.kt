package com.androidmocks.app

import android.annotation.SuppressLint
import androidx.core.net.toUri
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/** Process-wide serialization of Gallery publication and startup reconciliation.
 * Synchronous private preferences commits precede provider insertion. A unique
 * operation filename closes the insert-before-URI-journal crash window.
 * All public operations run on workers; no Activity or Context is retained.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal object GalleryPublicationJournal {
    private const val PREFS="pending-publishes"
    private const val MAX_ENTRIES=64
    private const val TTL_MS=7L*24*60*60*1000
    private const val TAG="GalleryRecovery"

    internal data class Entry(val token:String,val name:String,val mime:String,
                              val created:Long,val uri:String?=null) {
        init {
            require(token.matches(Regex("[0-9a-f-]{36}")) && UUID.fromString(token).toString()==token)
            require(mime in setOf("image/png","image/jpeg","video/mp4"))
            val extension=when(mime) {"image/png"->"png";"image/jpeg"->"jpg";else->"mp4"}
            require(name.matches(Regex("[A-Za-z0-9_-]{1,70}-$token\\.$extension")))
            require(created>0)
        }
        val video get()=mime=="video/mp4"
        val path get()=if(video) "Movies/AndroidMocks/" else "Pictures/AndroidMocks/"
        fun collection():Uri=if(video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun json()=JSONObject().put("name",name).put("mime",mime).put("created",created)
            .put("uri",uri?:JSONObject.NULL).toString()
        companion object {
            fun parse(token:String,value:String):Entry {
                val json=JSONObject(value)
                return Entry(token,json.getString("name"),json.getString("mime"),
                    json.getLong("created"),if(json.isNull("uri")) null else json.getString("uri"))
            }
        }
    }

    private fun prefs(context:Context,namespace:String)=context.getSharedPreferences(namespace,Context.MODE_PRIVATE)
    // KTX edit(commit=true) discards the commit Boolean; durability requires checking it.
    @SuppressLint("UseKtx")
    private fun save(context:Context,namespace:String,entry:Entry) {
        if(!prefs(context,namespace).edit().putString(entry.token,entry.json()).commit())
            throw IOException("Cannot persist Gallery recovery entry")
    }
    @SuppressLint("UseKtx") // Check synchronous commit result, not KTX Unit.
    private fun forget(context:Context,namespace:String,entry:Entry) {
        if(!prefs(context,namespace).edit().remove(entry.token).commit())
            throw IOException("Cannot clear Gallery recovery entry")
    }

    internal fun prepare(context:Context,name:String,mime:String,namespace:String=PREFS):Entry {
        val token=UUID.randomUUID().toString()
        val stem=name.substringBeforeLast('.').take(70)
        val extension=name.substringAfterLast('.')
        val entry=Entry(token,"$stem-$token.$extension",mime,System.currentTimeMillis())
        check(prefs(context,namespace).all.size<MAX_ENTRIES) { "Gallery recovery journal full" }
        save(context,namespace,entry)
        return entry
    }

    internal fun insert(context:Context,entry:Entry):Uri {
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,entry.name)
            put(MediaStore.MediaColumns.MIME_TYPE,entry.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,entry.path)
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        return requireNotNull(context.contentResolver.insert(entry.collection(),values)) {
            "Cannot create pending Gallery item"
        }
    }

    internal fun remember(context:Context,entry:Entry,uri:Uri,namespace:String=PREFS):Entry =
        entry.copy(uri=uri.toString()).also { save(context,namespace,it) }

    /** Recovery never trusts a saved URI by itself: exact token filename,
     * app ownership, MIME and relative path are revalidated on the collection.
     * A published item is terminal without any destructive call.
     */
    @Suppress("DEPRECATION")
    private fun reconcile(context:Context,entry:Entry):Boolean {
        val resolver=context.contentResolver
        val collection=entry.collection()
        val cols=arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,MediaStore.MediaColumns.MIME_TYPE)
        val selection="${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val args=arrayOf(entry.name,entry.path)
        val cursor=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.R)
            resolver.query(collection,cols,Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING,MediaStore.MATCH_INCLUDE)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION,selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,args)
            },null)
        else resolver.query(MediaStore.setIncludePending(collection),cols,selection,args,null)
        val found=requireNotNull(cursor) { "Gallery recovery query unavailable" }.use {
            if(!it.moveToFirst()) null else {
                val uri=ContentUris.withAppendedId(collection,it.getLong(0))
                val pending=it.getInt(1)
                check(!it.isNull(1) && pending in 0..1)
                check(it.getString(2)==context.packageName &&
                    it.getString(3)==entry.name && it.getString(4)==entry.path &&
                    it.getString(5)==entry.mime) { "Gallery recovery identity mismatch" }
                check(entry.uri==null || entry.uri==uri.toString()) { "Gallery recovery URI mismatch" }
                check(!it.moveToNext()) { "Ambiguous Gallery recovery identity" }
                uri to pending
            }
        }
        if(found==null) {
            // If the provider renamed a row, a known pending URI is unresolved,
            // not permission to delete a different row.
            return entry.uri?.let { PendingGalleryRows.pendingState(resolver,it.toUri())!=1 }?:true
        }
        val (uri,pending)=found
        if(pending==0) return true
        val removed=PendingGalleryRows.deleteIfPending(resolver,uri)
        return removed==1 || (removed==0 && PendingGalleryRows.pendingState(resolver,uri)!=1)
    }

    @Synchronized
    fun recover(context:Context,namespace:String=PREFS) {
        val now=System.currentTimeMillis()
        for((token,value) in prefs(context,namespace).all.toSortedMap()) {
            try {
                val entry=Entry.parse(token,value as String)
                if(reconcile(context,entry)) forget(context,namespace,entry)
                else if(now-entry.created>=TTL_MS) {
                    Log.w(TAG,"Expired unresolved Gallery entry $token; not a deletion")
                    forget(context,namespace,entry)
                }
            } catch(failure:Exception) {
                Log.w(TAG,"Unresolved Gallery recovery entry $token",failure)
                // A valid but permanently inaccessible entry may expire. Never
                // claim successful deletion, nor remove a corrupt record blindly.
                try {
                    val entry=Entry.parse(token,value as String)
                    if(now-entry.created>=TTL_MS) {
                        Log.w(TAG,"Expired inaccessible Gallery entry $token; not a deletion")
                        forget(context,namespace,entry)
                    }
                } catch(expiry:Exception) {
                    Log.w(TAG,"Retained malformed/unwritable Gallery entry",expiry)
                }
            }
        }
    }

    fun <T> publish(context:Context,name:String,mime:String,action:(Uri)->T):T =
        publishWithJournal(context,name,mime,PREFS,{ _,_ -> },action)

    internal enum class WriteBoundary { PREPARE, REMEMBER, FORGET }

    /** Shared production transaction with per-call boundary observer for isolated
     * native fault tests. No global fault state or provider replacement.
     * An injected IOException models a failed write, not physical exhaustion.
     */
    @Synchronized
    internal fun <T> publishWithJournal(context:Context,name:String,mime:String,namespace:String,
        beforeWrite:(WriteBoundary,Uri?)->Unit,action:(Uri)->T):T {
        recover(context,namespace)
        beforeWrite(WriteBoundary.PREPARE,null)
        var entry=prepare(context,name,mime,namespace)
        try {
            val uri=insert(context,entry)
            beforeWrite(WriteBoundary.REMEMBER,uri)
            entry=remember(context,entry,uri,namespace)
            val result=action(uri)
            check(PendingGalleryRows.pendingState(context.contentResolver,uri)==0) {
                "Gallery publication not confirmed"
            }
            // A failed journal clear after commit must not report export failure.
            try {
                beforeWrite(WriteBoundary.FORGET,uri)
                forget(context,namespace,entry)
            }
            catch(failure:IOException) { Log.w(TAG,"Published item remains journaled",failure) }
            return result
        } catch(failure:Throwable) {
            try { if(reconcile(context,entry)) forget(context,namespace,entry) }
            catch(cleanup:Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }
}
