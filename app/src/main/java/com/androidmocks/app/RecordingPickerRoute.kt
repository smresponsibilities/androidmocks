package com.androidmocks.app

import java.util.UUID

/** Main-thread ownership for one external video request. Only its opaque key is saved.
 * A configuration replacement may retain the live request/result; a cold Activity never
 * reconstructs an authorization from saved state or a returned content URI.
 */
internal class RecordingPickerRoute<T> {
    class Attempt internal constructor(val key:String,val project:String,val screen:ProjectMedia?)
    sealed interface Delivery<out T> {
        data class Open<T>(val project:String,val item:T):Delivery<T>
        data object RetiredProject:Delivery<Nothing>
        data object Busy:Delivery<Nothing>
    }
    private var selected:Pair<Attempt,T>?=null
    var waiting:Attempt?=null
        private set
    val unresolved:Boolean get()=waiting!=null || selected!=null

    fun begin(current:ProjectDocument?):Attempt? {
        if (current==null || unresolved) return null
        return Attempt(PREFIX+UUID.randomUUID(),current.projectId,current.screenMedia).also { waiting=it }
    }

    fun result(attempt:Attempt,item:T?):Boolean {
        if(waiting!==attempt) return false
        waiting=null
        if(item!=null) selected=attempt to item
        return true
    }

    fun resolve(current:ProjectDocument?,loading:Boolean,busy:Boolean):Delivery<T>? {
        val (attempt,item)=selected ?: return null
        if (loading) return null
        selected=null
        return when {
            current?.projectId!=attempt.project || current.screenMedia!=attempt.screen -> Delivery.RetiredProject
            busy -> Delivery.Busy
            else -> Delivery.Open(attempt.project,item)
        }
    }

    fun clear() { waiting=null; selected=null }

    companion object {
        private const val PREFIX="studio.recording."
        private val KEY=Regex("studio\\.recording\\.[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        fun restorableKeys(previous:List<String>?,waiting:String?):List<String> =
            (previous.orEmpty()+listOfNotNull(waiting)).filter(KEY::matches).distinct().takeLast(8)
    }
}
