package com.androidmocks.studio.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectDocumentCodecTest {
    @Test
    fun documentRoundTripsSemantically() {
        val document = ProjectDocument(
            title = "Product demo \"A\"",
            deviceId = "built-in-tall-frame",
            camera = CameraState.DEFAULT.withYaw(-92f).withPitch(18f).withZoom(0.7f),
            settings = StudioSettings.DEFAULT.withLightIntensity(1.2f).withFocusDistanceMeters(0.5f),
            exportFrame = ExportFrame.LANDSCAPE_16_9,
            timeline = CameraTimeline.EMPTY
                .upsert(0L, CameraState.DEFAULT)
                .upsert(12_000_000L, CameraState.DEFAULT.withYaw(130f)),
            playheadUs = 3_250_000L,
            motionEnabled = true,
            mediaSha256 = "a".repeat(64),
        )

        val encoded = ProjectDocumentCodec.encode(document)
        assertEquals(document, ProjectDocumentCodec.decode(encoded))
        assertEquals(encoded, ProjectDocumentCodec.encode(ProjectDocumentCodec.decode(encoded)))
    }

    @Test
    fun versionThreeDocumentRoundTripsRecordingFields() {
        val document = ProjectDocument(
            mediaSha256 = null,
            videoSha256 = "b".repeat(64),
            videoTrim = VideoTrimTimeline(
                sourceDurationUs = 12_000_000L,
                startUs = 1_500_000L,
                endUs = 9_000_000L,
            ),
        )

        val encoded = ProjectDocumentCodec.encode(document)

        assertTrue(encoded.contains("\"schemaVersion\":3"))
        assertEquals(document, ProjectDocumentCodec.decode(encoded))
        assertEquals(encoded, ProjectDocumentCodec.encode(ProjectDocumentCodec.decode(encoded)))
    }

    @Test
    fun versionTwoDocumentsMigrateWithoutRecordingFields() {
        val v2 = ProjectDocumentCodec.encode(ProjectDocument())
            .replace("\"schemaVersion\":3", "\"schemaVersion\":2")
            .replace(",\"videoSha256\":null,\"videoTrim\":null", "")
        val migrated = ProjectDocumentCodec.decode(v2)

        assertNull(migrated.videoSha256)
        assertNull(migrated.videoTrim)
        assertTrue(ProjectDocumentCodec.encode(migrated).startsWith("{\"schemaVersion\":3"))
    }

    @Test
    fun versionZeroMigratesWithStableDefaultsAndPreservesCamera() {
        val legacy = """
            {"schemaVersion":0,"projectId":"43f7e801-a209-4a4d-a97b-96ae8b2c370b","camera":{"yawDegrees":42,"pitchDegrees":-12,"distance":3.2}}
        """.trimIndent()

        val migrated = ProjectDocumentCodec.decode(legacy)

        assertEquals(42f, migrated.camera.yawDegrees, 0f)
        assertEquals(-12f, migrated.camera.pitchDegrees, 0f)
        assertEquals(3.2f, migrated.camera.distance, 0f)
        assertEquals(StudioSettings.DEFAULT, migrated.settings)
        assertEquals(CameraTimeline.EMPTY, migrated.timeline)
        assertEquals(0L, migrated.playheadUs)
        assertEquals(false, migrated.motionEnabled)
        assertEquals(com.androidmocks.studio.device.DeviceLibrary.DEFAULT_DEVICE_ID, migrated.deviceId)
        assertEquals(ExportFrame.PORTRAIT_9_16, migrated.exportFrame)
        assertEquals(migrated, ProjectDocumentCodec.decode(legacy))
    }

    @Test
    fun versionOneMigratesWithoutLosingSceneMotionOrMediaFields() {
        val legacy = """
            {"schemaVersion":1,"projectId":"43f7e801-a209-4a4d-a97b-96ae8b2c370b","title":"Legacy project","camera":{"yawDegrees":42,"pitchDegrees":-12,"distance":3.2},"settings":{"background":"BLUE_STUDIO","lightIntensity":1.1,"lightAzimuthDegrees":30,"lightElevationDegrees":40,"focusDistanceMeters":0.5,"blurAmount":0.25},"timeline":{"durationUs":60000000,"keyframes":[{"timeUs":0,"camera":{"yawDegrees":42,"pitchDegrees":0,"distance":3.8}},{"timeUs":2000000,"camera":{"yawDegrees":62,"pitchDegrees":0,"distance":3.8}}]},"playheadUs":1000000,"motionEnabled":true,"mediaSha256":null}
        """.trimIndent()

        val migrated = ProjectDocumentCodec.decode(legacy)

        assertEquals("Legacy project", migrated.title)
        assertEquals(com.androidmocks.studio.device.DeviceLibrary.DEFAULT_DEVICE_ID, migrated.deviceId)
        assertEquals(ExportFrame.PORTRAIT_9_16, migrated.exportFrame)
        assertEquals(BackgroundPreset.BLUE_STUDIO, migrated.settings.background)
        assertEquals(1.1f, migrated.settings.lightIntensity, 0f)
        assertEquals(2, migrated.timeline.keyframes.size)
        assertEquals(1_000_000L, migrated.playheadUs)
        assertTrue(migrated.motionEnabled)
    }

    @Test
    fun rejectsNewerSchemasNonFiniteValuesAndDuplicateKeyframes() {
        assertThrows(UnsupportedProjectVersionException::class.java) {
            ProjectDocumentCodec.decode("{\"schemaVersion\":4}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode("""{"schemaVersion":2,"projectId":"43f7e801-a209-4a4d-a97b-96ae8b2c370b","title":"x","deviceId":"built-in-soft-corner","exportFrame":"PORTRAIT_9_16","camera":{"yawDegrees":1e999,"pitchDegrees":0,"distance":3.8}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CameraTimeline.of(listOf(CameraKeyframe(1L, CameraState.DEFAULT), CameraKeyframe(1L, CameraState.DEFAULT)))
        }
    }

    @Test
    fun rejectsExcessivelyNestedJsonBeforeRecursiveParsingCanGrowUnbounded() {
        val deeplyNested = "[".repeat(40) + "0" + "]".repeat(40)
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(deeplyNested)
        }
    }

    @Test
    fun serializesOnlyAnAppLocalContentHashForMedia() {
        val document = ProjectDocument(mediaSha256 = "b".repeat(64))
        val encoded = ProjectDocumentCodec.encode(document)

        assertTrue(encoded.contains("\"mediaSha256\":\"${"b".repeat(64)}\""))
        assertTrue(!encoded.contains("content://"))
        assertEquals(document, ProjectDocumentCodec.decode(encoded))
    }

    @Test
    fun rejectsMissingFieldsUnknownDevicesUnknownPresetsAndOutOfRangeValues() {
        val valid = ProjectDocumentCodec.encode(ProjectDocument())

        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace(",\"mediaSha256\":null", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace(",\"deviceId\":\"built-in-soft-corner\"", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace(",\"exportFrame\":\"PORTRAIT_9_16\"", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(
                valid.replace("\"deviceId\":\"built-in-soft-corner\"", "\"deviceId\":\"../escape\""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(
                valid.replace("\"deviceId\":\"built-in-soft-corner\"", "\"deviceId\":\"\""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(
                valid.replace("\"exportFrame\":\"PORTRAIT_9_16\"", "\"exportFrame\":\"UNKNOWN_FRAME\""),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace("GRAPHITE", "UNKNOWN_PRESET"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace("\"yawDegrees\":22.0", "\"yawDegrees\":181.0"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace("\"durationUs\":60000000", "\"durationUs\":1000"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectDocumentCodec.decode(valid.replace("\"playheadUs\":0", "\"playheadUs\":60000001"))
        }
    }

    @Test
    fun roundTripsImportedDeviceIds() {
        val document = ProjectDocument().copy(deviceId = "user-tall-phone")

        val encoded = ProjectDocumentCodec.encode(document)

        assertEquals(document, ProjectDocumentCodec.decode(encoded))
        assertTrue(encoded.contains("\"deviceId\":\"user-tall-phone\""))
    }

    @Test
    fun roundTripsBlurRangeAndDefaultsForDocumentsWithoutIt() {
        val ranged = ProjectDocument().copy(settings = StudioSettings.DEFAULT.withBlurRange(2f))

        assertEquals(ranged, ProjectDocumentCodec.decode(ProjectDocumentCodec.encode(ranged)))

        val legacy = ProjectDocumentCodec.encode(ProjectDocument())
            .replace(",\"blurRange\":1.0", "")
        assertEquals(
            StudioSettings.DEFAULT_BLUR_RANGE,
            ProjectDocumentCodec.decode(legacy).settings.blurRange,
            0f,
        )
    }
}
