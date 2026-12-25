package com.androidmocks.studio.model

import com.androidmocks.studio.device.DeviceLibrary
import java.util.UUID

/** Versioned, app-local project state. Media is addressed only by its content hash, never by URI. */
data class ProjectDocument(
    val projectId: String = UUID.randomUUID().toString(),
    val title: String = DEFAULT_TITLE,
    val deviceId: String = DeviceLibrary.DEFAULT_DEVICE_ID,
    val camera: CameraState = CameraState.DEFAULT,
    val settings: StudioSettings = StudioSettings.DEFAULT,
    val exportFrame: ExportFrame = ExportFrame.PORTRAIT_9_16,
    val timeline: CameraTimeline = CameraTimeline.EMPTY,
    val playheadUs: Long = 0L,
    val motionEnabled: Boolean = false,
    val mediaSha256: String? = null,
    val videoSha256: String? = null,
    val videoTrim: VideoTrimTimeline? = null,
) {
    init {
        require(projectId.matches(UUID_PATTERN)) { "Project ID must be a UUID." }
        require(title.isNotBlank() && title.length <= MAX_TITLE_LENGTH) { "Project title is invalid." }
        // Built-in and imported device IDs share one bounded format; catalog membership is resolved
        // when the scene loads, falling back to the default built-in device.
        require(deviceId.matches(DEVICE_ID_PATTERN)) { "Project device ID is invalid." }
        require(camera.isValidForTimeline()) { "Project camera values are invalid." }
        require(playheadUs in 0L..CameraTimeline.MAX_DURATION_US) { "Project playhead is outside the timeline." }
        require(mediaSha256 == null || mediaSha256.matches(SHA256_PATTERN)) { "Project media hash is invalid." }
        require(videoSha256 == null || videoSha256.matches(SHA256_PATTERN)) { "Project recording hash is invalid." }
        require((videoTrim == null) == (videoSha256 == null)) {
            "Project recording trim and hash must be set together."
        }
        require(settings.isValidForProject()) { "Project studio settings are invalid." }
    }

    companion object {
        const val SCHEMA_VERSION = 3
        const val DEFAULT_TITLE = "Untitled project"
        const val MAX_TITLE_LENGTH = 120
        private val UUID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        private val DEVICE_ID_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")
    }
}

private fun StudioSettings.isValidForProject(): Boolean =
    lightIntensity.isFinite() && lightIntensity in StudioSettings.MIN_LIGHT_INTENSITY..StudioSettings.MAX_LIGHT_INTENSITY &&
        lightAzimuthDegrees.isFinite() && lightAzimuthDegrees in StudioSettings.MIN_LIGHT_AZIMUTH_DEGREES..StudioSettings.MAX_LIGHT_AZIMUTH_DEGREES &&
        lightElevationDegrees.isFinite() && lightElevationDegrees in StudioSettings.MIN_LIGHT_ELEVATION_DEGREES..StudioSettings.MAX_LIGHT_ELEVATION_DEGREES &&
        focusDistanceMeters.isFinite() && focusDistanceMeters in StudioSettings.MIN_FOCUS_DISTANCE_METERS..StudioSettings.MAX_FOCUS_DISTANCE_METERS &&
        blurAmount.isFinite() && blurAmount in StudioSettings.MIN_BLUR_AMOUNT..StudioSettings.MAX_BLUR_AMOUNT &&
        blurRange.isFinite() && blurRange in StudioSettings.MIN_BLUR_RANGE..StudioSettings.MAX_BLUR_RANGE
