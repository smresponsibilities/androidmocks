package com.androidmocks.app

/** A read-only recovery hint scoped to one active Gallery attempt. Never a share grant. */
internal class GalleryAbortRecovery<T> {
    data class Hint<T>(val project:String,val generation:Long,val identity:T,val previousUnconfirmed:Boolean)

    private var held:Hint<T>?=null

    fun arm(project:String,generation:Long,identity:T,previousUnconfirmed:Boolean) {
        held=Hint(project,generation,identity,previousUnconfirmed)
    }

    fun clear() { held=null }

    fun finish(project:String?,generation:Long,cancelledBeforeVisibility:Boolean):Hint<T>? {
        val owner=held ?: return null
        if(owner.generation!=generation) return null
        held=null
        return owner.takeIf { cancelledBeforeVisibility && it.project==project }
    }
}
