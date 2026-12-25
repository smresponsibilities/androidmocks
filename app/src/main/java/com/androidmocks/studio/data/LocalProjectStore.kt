package com.androidmocks.studio.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.androidmocks.studio.model.ProjectArchiveCodec
import com.androidmocks.studio.model.ProjectDocument
import com.androidmocks.studio.model.ProjectDocumentCodec
import com.androidmocks.studio.model.UnsupportedProjectVersionException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class ProjectRestoreResult(
    val document: ProjectDocument,
    val screenshot: Bitmap?,
    val mediaMissing: Boolean,
    val statusMessage: String?,
    val readOnly: Boolean,
)

/** Stores one local project revision and hash-addressed imported media in app-private files. */
internal class LocalProjectStore(private val directory: File) {
    private val projectFile = File(directory, PROJECT_FILE_NAME)
    private val backupFile = File(directory, BACKUP_FILE_NAME)
    private val mediaDirectory = File(directory, MEDIA_DIRECTORY_NAME)

    @Synchronized
    fun load(): ProjectRestoreResult {
        cleanupTemporaryFiles(directory)
        val current = decodeFile(projectFile)
        if (current is DecodedProject.Valid) {
            val restored = restore(current.document, null)
            val backup = decodeFile(backupFile)
            if (backup is DecodedProject.Unsupported) {
                return restored.copy(statusMessage = backup.error.message, readOnly = true)
            }
            return restored
        }
        if (current is DecodedProject.Unsupported) {
            return ProjectRestoreResult(
                document = ProjectDocument(),
                screenshot = null,
                mediaMissing = false,
                statusMessage = current.error.message,
                readOnly = true,
            )
        }

        val backup = decodeFile(backupFile)
        if (backup is DecodedProject.Valid) {
            val message = if (current is DecodedProject.Invalid) {
                "Recovered the last valid local project revision."
            } else {
                "Recovered the saved local project revision."
            }
            return restore(backup.document, message)
        }
        if (backup is DecodedProject.Unsupported) {
            return ProjectRestoreResult(
                ProjectDocument(), null, false, backup.error.message, readOnly = true,
            )
        }

        val exists = projectFile.exists() || backupFile.exists()
        return ProjectRestoreResult(
            document = ProjectDocument(),
            screenshot = null,
            mediaMissing = false,
            statusMessage = if (exists) "Project data could not be restored; the original files were preserved." else null,
            readOnly = exists,
        )
    }

    @Synchronized
    fun persistScreenshot(bitmap: Bitmap): String {
        require(!bitmap.isRecycled && bitmap.width in 1..MAX_MEDIA_DIMENSION && bitmap.height in 1..MAX_MEDIA_DIMENSION) {
            "Screenshot dimensions exceed the local project limit."
        }
        val encoded = ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Screenshot PNG encoding failed." }
            output.toByteArray()
        }
        require(encoded.size <= MAX_MEDIA_BYTES) { "Screenshot is too large to store in this project." }
        val hash = sha256(encoded)
        if (!mediaDirectory.exists() && !mediaDirectory.mkdirs()) throw IOException("Could not create local project media storage.")
        val target = mediaFile(hash)
        val existingIsValid = target.isFile && target.length() in 1..MAX_MEDIA_BYTES.toLong() &&
            runCatching { sha256(target.readBytes()) == hash }.getOrDefault(false)
        if (!existingIsValid) atomicWrite(target, encoded)
        return hash
    }

    @Synchronized
    fun save(document: ProjectDocument) {
        val serialized = ProjectDocumentCodec.encode(document).toByteArray(Charsets.UTF_8)
        require(serialized.size <= MAX_DOCUMENT_BYTES) { "Project data exceeds the local storage limit." }
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create local project storage.")

        val current = decodeFile(projectFile)
        if (current is DecodedProject.Unsupported) throw current.error
        val backup = decodeFile(backupFile)
        if (backup is DecodedProject.Unsupported) throw backup.error
        val previousBytes = if (current is DecodedProject.Valid) projectFile.readBytes() else null
        if (previousBytes != null && !previousBytes.contentEquals(serialized)) {
            atomicWrite(backupFile, previousBytes)
        }
        atomicWrite(projectFile, serialized)
    }

    /** Stores one hash-addressed screen recording; recordings are not carried inside archives. */
    @Synchronized
    fun persistVideo(bytes: ByteArray): String {
        require(bytes.size in 1..MAX_VIDEO_BYTES) {
            "Recording exceeds the ${MAX_VIDEO_BYTES / (1024 * 1024)} MiB local storage limit or is empty."
        }
        val hash = sha256(bytes)
        if (!mediaDirectory.exists() && !mediaDirectory.mkdirs()) {
            throw IOException("Could not create local project media storage.")
        }
        val target = videoFile(hash)
        val existingIsValid = target.isFile && target.length() == bytes.size.toLong() &&
            runCatching { sha256(target.readBytes()) == hash }.getOrDefault(false)
        if (!existingIsValid) atomicWrite(target, bytes)
        return hash
    }

    /** App-private path of one stored recording; callers must check that the file exists. */
    @Synchronized
    fun videoPath(hash: String): File {
        require(hash.matches(Regex("[0-9a-f]{64}"))) { "Project recording hash is invalid." }
        return videoFile(hash)
    }

    /** Reads the raw inputs for a portable archive; media must be present when the project references it. */
    @Synchronized
    fun archiveInputs(): ProjectArchiveCodec.Inputs {
        if (!projectFile.isFile) throw IOException("There is no saved project to export yet.")
        val json = projectFile.readText(Charsets.UTF_8)
        val document = ProjectDocumentCodec.decode(json)
        require(document.videoSha256 == null) {
            "Projects with screen recordings cannot be exported as archives yet."
        }
        val hash = document.mediaSha256
            ?: return ProjectArchiveCodec.Inputs(projectJson = json, mediaBytes = null)
        val file = mediaFile(hash)
        require(file.isFile && file.length() in 1..MAX_MEDIA_BYTES.toLong()) {
            "Project screenshot is missing; reimport it before exporting the project."
        }
        return ProjectArchiveCodec.Inputs(projectJson = json, mediaBytes = file.readBytes())
    }

    /**
     * Replaces the stored project with one imported from a validated archive. The archive media
     * must match the document's SHA-256 reference. Returns the decoded document.
     */
    @Synchronized
    fun importDocument(json: String, mediaBytes: ByteArray?): ProjectDocument {
        val document = ProjectDocumentCodec.decode(json)
        require(document.videoSha256 == null) {
            "Archives do not include screen recordings; reimport the recording after importing."
        }
        val hash = document.mediaSha256
        if (hash != null) {
            require(mediaBytes != null) { "Project screenshot is missing from the archive." }
            require(mediaBytes.size in 1..MAX_MEDIA_BYTES) {
                "Project screenshot exceeds the local storage limit."
            }
            require(sha256(mediaBytes) == hash) {
                "Archive screenshot does not match the project's SHA-256 reference."
            }
            persistMediaBytes(mediaBytes, hash)
        }
        save(document)
        return document
    }

    private fun persistMediaBytes(bytes: ByteArray, hash: String) {
        require(hash.matches(Regex("[0-9a-f]{64}"))) { "Project media hash is invalid." }
        if (!mediaDirectory.exists() && !mediaDirectory.mkdirs()) {
            throw IOException("Could not create local project media storage.")
        }
        val target = mediaFile(hash)
        val existingIsValid = target.isFile && target.length() == bytes.size.toLong() &&
            runCatching { sha256(target.readBytes()) == hash }.getOrDefault(false)
        if (!existingIsValid) atomicWrite(target, bytes)
    }

    private fun restore(document: ProjectDocument, priorMessage: String?): ProjectRestoreResult {
        cleanupUnusedMedia(document)
        val hash = document.mediaSha256 ?: return restoreVideo(document, priorMessage, null)
        val file = mediaFile(hash)
        if (!file.isFile || file.length() !in 1..MAX_MEDIA_BYTES.toLong() || runCatching { sha256(file.readBytes()) }.getOrNull() != hash) {
            return restoreVideo(
                document,
                priorMessage,
                "Project screenshot is missing or failed its integrity check; reimport it to restore the preview.",
            )
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth !in 1..MAX_MEDIA_DIMENSION || bounds.outHeight !in 1..MAX_MEDIA_DIMENSION) {
            return restoreVideo(
                document,
                priorMessage,
                "Project screenshot dimensions are invalid; reimport it to restore the preview.",
            )
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        if (bitmap == null) {
            return restoreVideo(
                document,
                priorMessage,
                "Project screenshot could not be decoded; reimport it to restore the preview.",
            )
        }
        return restoreVideo(document, priorMessage, null, screenshot = bitmap)
    }

    private fun restoreVideo(
        document: ProjectDocument,
        priorMessage: String?,
        screenshotMessage: String?,
        screenshot: Bitmap? = null,
    ): ProjectRestoreResult {
        val videoHash = document.videoSha256
        val videoMessage = if (videoHash == null) {
            null
        } else {
            val file = videoFile(videoHash)
            if (!file.isFile || file.length() !in 1..MAX_VIDEO_BYTES.toLong() ||
                runCatching { sha256(file.readBytes()) }.getOrNull() != videoHash
            ) {
                "Project recording is missing or failed its integrity check; reimport it."
            } else {
                null
            }
        }
        val message = listOfNotNull(priorMessage, screenshotMessage, videoMessage).joinToString(" ")
        return ProjectRestoreResult(document, screenshot, screenshotMessage != null, message.ifEmpty { null }, false)
    }

    private fun decodeFile(file: File): DecodedProject {
        if (!file.isFile) return DecodedProject.Missing
        return try {
            require(file.length() in 1..MAX_DOCUMENT_BYTES.toLong()) { "Project file size is invalid." }
            val json = file.readText(Charsets.UTF_8)
            DecodedProject.Valid(ProjectDocumentCodec.decode(json))
        } catch (error: UnsupportedProjectVersionException) {
            DecodedProject.Unsupported(error)
        } catch (error: Exception) {
            val json = if (file.length() in 1..MAX_DOCUMENT_BYTES.toLong()) {
                runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            } else {
                null
            }
            val futureVersion = json?.let { FUTURE_SCHEMA_VERSION.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }
            if (futureVersion != null && futureVersion > ProjectDocument.SCHEMA_VERSION.toLong()) {
                DecodedProject.Unsupported(UnsupportedProjectVersionException(futureVersion))
            } else {
                DecodedProject.Invalid(error)
            }
        }
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IOException("Project file has no parent directory.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create local project storage.")
        val temporary = File(parent, "${target.name}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    private fun cleanupUnusedMedia(document: ProjectDocument) {
        val backup = decodeFile(backupFile)
        if (backup is DecodedProject.Unsupported) return
        val backupDocument = (backup as? DecodedProject.Valid)?.document
        val keep = buildSet {
            document.mediaSha256?.let(::add)
            document.videoSha256?.let(::add)
            backupDocument?.mediaSha256?.let(::add)
            backupDocument?.videoSha256?.let(::add)
        }
        mediaDirectory.listFiles()?.forEach { file ->
            val hash = file.nameWithoutExtension
            if (hash.matches(Regex("[0-9a-f]{64}")) &&
                file.extension in setOf("png", "mp4") &&
                hash !in keep
            ) {
                file.delete()
            }
        }
    }

    private fun cleanupTemporaryFiles(parent: File) {
        parent.listFiles()?.forEach { file ->
            if (file.isDirectory) cleanupTemporaryFiles(file)
            else if (file.name.endsWith(".tmp")) file.delete()
        }
    }

    private fun mediaFile(hash: String): File = File(mediaDirectory, "$hash.png")

    private fun videoFile(hash: String): File = File(mediaDirectory, "$hash.mp4")

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private sealed interface DecodedProject {
        data object Missing : DecodedProject
        data class Valid(val document: ProjectDocument) : DecodedProject
        data class Invalid(val error: Exception) : DecodedProject
        data class Unsupported(val error: UnsupportedProjectVersionException) : DecodedProject
    }

    private companion object {
        const val PROJECT_FILE_NAME = "project.json"
        const val BACKUP_FILE_NAME = "project.json.bak"
        const val MEDIA_DIRECTORY_NAME = "media"
        const val MAX_DOCUMENT_BYTES = 256 * 1024
        const val MAX_MEDIA_BYTES = 32 * 1024 * 1024
        const val MAX_VIDEO_BYTES = 64 * 1024 * 1024
        const val MAX_MEDIA_DIMENSION = 2048
        val FUTURE_SCHEMA_VERSION = Regex("\"schemaVersion\"\\s*:\\s*(\\d+)")
    }
}
