package com.androidmocks.studio.data

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidmocks.studio.model.CameraState
import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.ProjectDocumentCodec
import com.androidmocks.studio.model.UnsupportedProjectVersionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProjectRecoveryTest {
    @Test
    fun privateStoreRestoresProjectAndVerifiedScreenshotInANewStoreInstance() {
        val directory = testDirectory()
        val bitmap = Bitmap.createBitmap(32, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        try {
            val store = LocalProjectStore(directory)
            val hash = store.persistScreenshot(bitmap)
            val saved = ProjectDocument(
                camera = CameraState.DEFAULT.withYaw(73f),
                playheadUs = 2_500_000L,
                mediaSha256 = hash,
            )
            store.save(saved)

            val restored = LocalProjectStore(directory).load()
            assertEquals(saved, restored.document)
            assertFalse(restored.mediaMissing)
            assertNotNull(restored.screenshot)
            assertEquals(32, restored.screenshot?.width ?: -1)
            assertEquals(48, restored.screenshot?.height ?: -1)
            restored.screenshot?.recycle()
        } finally {
            bitmap.recycle()
            directory.deleteRecursively()
        }
    }

    @Test
    fun corruptLatestRevisionRecoversThePreviousValidRevision() {
        val directory = testDirectory()
        val store = LocalProjectStore(directory)
        val firstRevision = ProjectDocument(camera = CameraState.DEFAULT.withYaw(20f))
        try {
            store.save(firstRevision)
            store.save(firstRevision.copy(camera = CameraState.DEFAULT.withYaw(100f)))
            File(directory, "project.json").writeText("{broken project data")

            val recovered = LocalProjectStore(directory).load()

            assertEquals(firstRevision, recovered.document)
            assertTrue(recovered.statusMessage.orEmpty().contains("Recovered"))
            assertFalse(recovered.readOnly)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun schemaMigrationKeepsTheOriginalRevisionAsBackup() {
        val directory = testDirectory()
        val legacy = """{"schemaVersion":0,"projectId":"43f7e801-a209-4a4d-a97b-96ae8b2c370b","camera":{"yawDegrees":42,"pitchDegrees":-12,"distance":3.2}}"""
        try {
            directory.mkdirs()
            File(directory, "project.json").writeText(legacy)
            val store = LocalProjectStore(directory)
            val migrated = store.load().document

            store.save(migrated)

            assertTrue(File(directory, "project.json").readText().contains("\"schemaVersion\":2"))
            assertEquals(legacy, File(directory, "project.json.bak").readText())
            assertEquals(migrated, ProjectDocumentCodec.decode(File(directory, "project.json").readText()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun newerSchemaIsPreservedAndOpenedReadOnly() {
        val directory = testDirectory()
        try {
            directory.mkdirs()
            val original = "{\"schemaVersion\":99,\"futureField\":true}"
            File(directory, "project.json").writeText(original)

            val restored = LocalProjectStore(directory).load()

            assertTrue(restored.readOnly)
            assertTrue(restored.statusMessage.orEmpty().contains("newer schema"))
            assertEquals(original, File(directory, "project.json").readText())
            assertThrows(UnsupportedProjectVersionException::class.java) {
                LocalProjectStore(directory).save(ProjectDocument())
            }
            assertEquals(original, File(directory, "project.json").readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun modifiedHashedScreenshotIsRejectedWithoutDiscardingSceneData() {
        val directory = testDirectory()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            val store = LocalProjectStore(directory)
            val hash = store.persistScreenshot(bitmap)
            val saved = ProjectDocument(camera = CameraState.DEFAULT.withYaw(-45f), mediaSha256 = hash)
            store.save(saved)
            File(File(directory, "media"), "$hash.png").writeText("tampered media")

            val restored = LocalProjectStore(directory).load()

            assertEquals(saved, restored.document)
            assertTrue(restored.mediaMissing)
            assertTrue(restored.statusMessage.orEmpty().contains("reimport"))
        } finally {
            bitmap.recycle()
            directory.deleteRecursively()
        }
    }

    @Test
    fun startupCleanupRemovesUnreferencedMediaButKeepsCurrentAndBackupMedia() {
        val directory = testDirectory()
        val store = LocalProjectStore(directory)
        try {
            val firstHash = persistSolidBitmap(store, Color.RED)
            store.save(ProjectDocument(mediaSha256 = firstHash))
            val secondHash = persistSolidBitmap(store, Color.GREEN)
            store.save(ProjectDocument(mediaSha256 = secondHash))
            val unreferencedHash = persistSolidBitmap(store, Color.BLUE)

            val restored = LocalProjectStore(directory).load()
            try {
                assertEquals(secondHash, restored.document.mediaSha256)
                assertTrue(File(File(directory, "media"), "$firstHash.png").isFile)
                assertTrue(File(File(directory, "media"), "$secondHash.png").isFile)
                assertFalse(File(File(directory, "media"), "$unreferencedHash.png").exists())
                assertNotNull(restored.screenshot)
            } finally {
                restored.screenshot?.recycle()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun persistSolidBitmap(store: LocalProjectStore, color: Int): String {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return try {
            store.persistScreenshot(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun testDirectory(): File = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "project-recovery-${UUID.randomUUID()}",
    )
}
