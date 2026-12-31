package com.androidmocks.app

import com.androidmocks.model.SceneLightDirection
import com.androidmocks.model.ScreenFit
import com.androidmocks.model.StageCinemaTrack
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StudioBackground
import com.androidmocks.model.StudioLighting
import com.androidmocks.model.StudioDevice
import java.security.MessageDigest

internal enum class FixedStageSlot { PRIMARY, COMPANION, THIRD }

/** A picker authorization belongs to one exact saved revision and one explicit slot. */
internal data class FixedStageRevision(val id:String,val digest:String) {
    companion object {
        fun of(document:ProjectDocument):FixedStageRevision =
            FixedStageRevision(document.projectId,MessageDigest.getInstance("SHA-256")
                .digest(ProjectJson.encode(document)).joinToString("") { "%02x".format(it) })
    }
}

/** Copy only the Stage's appearance, never a device, screen, camera, or motion.
 * Existing v8 projects can be reused as templates without changing their format. */
internal data class FixedStageAppearance(
    val lighting:StudioLighting,
    val background:StudioBackground,
    val customRgb:Int?,
    val aspect:StillAspect,
    val direction:SceneLightDirection?=null,
) {
    companion object {
        fun of(project:ProjectDocument):FixedStageAppearance {
            checkNotNull(project.stageCompanion)
            return FixedStageAppearance(project.scene.lighting,project.scene.background,
                project.scene.customBackgroundRgb,project.stillExport.aspect,project.scene.lightDirection)
        }
    }
}

internal data class FixedStageLookSource(val revision:FixedStageRevision,val appearance:FixedStageAppearance)

internal sealed interface FixedStageEdit {
    fun apply(document:ProjectDocument):ProjectDocument

    data class Appearance(val value:FixedStageAppearance):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCompanion)
            return document.edit(scene=document.scene.copy(lighting=value.lighting,
                background=value.background,customBackgroundRgb=value.customRgb,lightDirection=value.direction),
                stillExport=document.stillExport.copy(aspect=value.aspect))
        }
    }

    data class Cinema(val track:StageCinemaTrack):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCinema)
            return document.edit(stageCinema=track)
        }
    }

    data class CompanionDevice(val device:StudioDevice,val slot:FixedStageSlot=FixedStageSlot.COMPANION):FixedStageEdit {
        override fun apply(document:ProjectDocument)=when(slot) {
            FixedStageSlot.COMPANION -> document.edit(stageCompanion=checkNotNull(document.stageCompanion).copy(device=device))
            FixedStageSlot.THIRD -> document.edit(stageThird=checkNotNull(document.stageThird).copy(device=device))
            FixedStageSlot.PRIMARY -> error("This editor controls only additional devices")
        }
    }

    data class Light(val lighting:StudioLighting):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCompanion)
            return document.edit(scene=document.scene.copy(lighting=lighting,lightDirection=null))
        }
    }

    data class Direction(val direction:SceneLightDirection):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCompanion)
            return document.edit(scene=document.scene.copy(lightDirection=direction))
        }
    }

    data class Backdrop(val background:StudioBackground):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCompanion)
            return document.edit(scene=document.scene.copy(background=background,customBackgroundRgb=null))
        }
    }

    data class Framing(val aspect:StillAspect):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            checkNotNull(document.stageCompanion)
            return document.edit(stillExport=document.stillExport.copy(aspect=aspect))
        }
    }

    data class Fit(val slot:FixedStageSlot,val fit:ScreenFit):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            val companion=checkNotNull(document.stageCompanion)
            return when(slot) {
                FixedStageSlot.PRIMARY -> document.edit(screenFit=fit.name)
                FixedStageSlot.COMPANION -> document.edit(stageCompanion=companion.copy(screenFit=fit))
                FixedStageSlot.THIRD -> document.edit(stageThird=checkNotNull(document.stageThird).copy(screenFit=fit))
            }
        }
    }

    data class Screen(val slot:FixedStageSlot,val media:ProjectMedia?):FixedStageEdit {
        override fun apply(document:ProjectDocument):ProjectDocument {
            val companion=checkNotNull(document.stageCompanion)
            return when(slot) {
                FixedStageSlot.PRIMARY -> document.edit(screenMedia=media)
                FixedStageSlot.COMPANION -> document.edit(stageCompanion=companion.copy(screenMedia=media))
                FixedStageSlot.THIRD -> document.edit(stageThird=checkNotNull(document.stageThird).copy(screenMedia=media))
            }
        }
    }
}
