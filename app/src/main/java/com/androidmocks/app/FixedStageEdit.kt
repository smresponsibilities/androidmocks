package com.androidmocks.app

import com.androidmocks.model.ScreenFit
import com.androidmocks.model.StudioDevice
import java.security.MessageDigest

internal enum class FixedStageSlot { PRIMARY, COMPANION }

/** A picker authorization belongs to one exact saved revision and one explicit slot. */
internal data class FixedStageRevision(val id:String,val digest:String) {
    companion object {
        fun of(document:ProjectDocument):FixedStageRevision =
            FixedStageRevision(document.projectId,MessageDigest.getInstance("SHA-256")
                .digest(ProjectJson.encode(document)).joinToString("") { "%02x".format(it) })
    }
}

internal sealed interface FixedStageEdit {
    fun apply(document:ProjectDocument):ProjectDocument

    data class CompanionDevice(val device:StudioDevice):FixedStageEdit {
        override fun apply(document:ProjectDocument) =
            document.edit(stageCompanion=checkNotNull(document.stageCompanion).copy(device=device))
    }

    data class Fit(val slot:FixedStageSlot,val fit:ScreenFit):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            val companion=checkNotNull(document.stageCompanion)
            return when(slot) {
                FixedStageSlot.PRIMARY -> document.edit(screenFit=fit.name)
                FixedStageSlot.COMPANION -> document.edit(stageCompanion=companion.copy(screenFit=fit))
            }
        }
    }

    data class Screen(val slot:FixedStageSlot,val media:ProjectMedia?):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            val companion=checkNotNull(document.stageCompanion)
            return when(slot) {
                FixedStageSlot.PRIMARY -> document.edit(screenMedia=media)
                FixedStageSlot.COMPANION -> document.edit(stageCompanion=companion.copy(screenMedia=media))
            }
        }
    }
}
