package com.androidmocks.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

/** Stable identities for user actions whose Compose content is replaced or
 * moved into a different Android window during the compact Studio journey.
 * Do not add extra accessibility nodes or replace a control's visible label.
 */
internal object StudioActionId {
    const val JUMP_REVIEW_IN="motion_review_jump_in_action"
    const val JUMP_REVIEW_OUT="motion_review_jump_out_action"
    const val MOTION_CURVE="studio_motion_curve_input"
    const val EDIT_REVIEW_RANGE="motion_edit_review_range"
    const val CANCEL_REVIEW_RANGE="motion_cancel_review_range"
    const val OPEN_TRIM="motion_open_trim"
    const val OPEN_COPY_RANGE="motion_open_copy_range"
    const val RETRY_PROJECT_SAVE="studio_retry_project_save"
    const val RETRY_RENDERER="studio_retry_renderer"
    const val PROJECT_RECOVERY_COPY="studio_project_recovery_copy"
    const val RECOVERY_MISSING_SCREEN="studio_recovery_missing_screen"
    const val ADD_FIRST_POSE="studio_add_first_motion_pose"
    const val PROJECT_NAME="studio_project_name"
    const val CREATE_PROJECT="studio_create_project"
    const val PROJECT_COPY_SAVED="studio_project_copy_saved"
    const val PROJECT_OPEN_ERROR="studio_project_open_error"
    const val OPEN_SAVED_COPY="studio_open_saved_copy"
    const val CLOSE_PROJECTS="studio_close_projects"
    const val CONFIRM_TRIM="motion_confirm_trim"
    const val CANCEL_TRIM="motion_cancel_trim"
    const val ORBIT_REVEAL="studio_action_orbit_reveal"
    const val END_POSE="studio_action_end_pose"
    const val NEXT_FRAME="studio_action_next_frame"
    const val INSERT_POSE="studio_action_insert_pose"
    const val MOTION_TIMING_OPEN="studio_motion_timing_open"
    const val MOTION_TIMING_APPLY="studio_motion_timing_apply"
    const val MOTION_TIMING_CANCEL="studio_motion_timing_cancel"
    const val PLAYBACK="studio_action_playback"
    const val PICK_SCREEN_IMAGE="studio_pick_screen_image"
    const val SCREEN_IMAGE_ERROR="studio_screen_image_error"
    const val REMOVE_SCREEN_IMAGE="studio_remove_screen_image"
    const val UNDO_REMOVE_SCREEN_IMAGE="studio_undo_remove_screen_image"
    const val UNDO_SCENE="studio_undo_scene"
    const val REDO_SCENE="studio_redo_scene"
    const val EXPORT="studio_action_export"
    const val SAVE_GALLERY="studio_action_save_gallery"
    const val SAVE_FILES="studio_action_save_files"
    const val CANCEL_EXPORT="studio_action_cancel_export"
    const val REVIEW_GALLERY="studio_action_review_gallery"
    const val SHARE_REVIEW="studio_action_share_gallery_review"
    const val CLOSE_REVIEW="studio_action_close_gallery_review"
    const val DISPLAYED_PLAYHEAD="studio_state_playhead"
    const val EXPORT_PLAYHEAD="studio_state_export_playhead"
    const val EXPORT_STATUS="studio_state_export_status"
    const val REVIEW_DIMENSIONS="studio_state_review_dimensions"
    const val REVIEW_IMAGE="studio_state_review_image"
}

internal fun Modifier.studioActionId(id:String):Modifier =
    testTag(id).semantics { testTagsAsResourceId=true }
