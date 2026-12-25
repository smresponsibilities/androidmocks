package com.androidmocks.studio.data

import com.androidmocks.studio.device.DeviceDefinition
import com.androidmocks.studio.device.GlbDeviceValidator
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists validated imported devices as one manifest plus one GLB per device ID in app-private
 * storage. Every method is synchronous, bounded by [GlbDeviceValidator]'s import limits and must
 * run on an IO worker; all methods are synchronized so concurrent workers stay consistent. Source
 * media never leaves this directory. Corrupt or invalid stored pairs are skipped on load and left
 * in place so their original bytes are preserved.
 */
class LocalDeviceStore(private val directory: File) {

    /** Reads a bounded GLB from a caller-owned stream without closing it and stores the pair. */
    @Synchronized
    fun persist(manifestJson: String, glbSource: InputStream): DeviceDefinition {
        val bytes = readBoundedBytes(
            glbSource,
            GlbDeviceValidator.MAX_FILE_BYTES,
            "The selected GLB exceeds the 50 MiB import limit.",
        )
        return persist(manifestJson, bytes)
    }

    @Synchronized
    fun persist(manifestJson: String, glbBytes: ByteArray): DeviceDefinition {
        val manifest = GlbDeviceValidator.parseManifest(manifestJson)
        require(manifest.id.matches(SAFE_ID)) {
            "Device ID may only contain letters, numbers, hyphens and underscores."
        }
        val report = GlbDeviceValidator.validate(glbBytes, manifest)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create local device storage.")
        }
        atomicWrite(deviceFile(manifest.id), glbBytes)
        atomicWrite(manifestFile(manifest.id), manifestJson.toByteArray(StandardCharsets.UTF_8))
        return report.deviceDefinition
    }

    /** Revalidates every stored pair against its manifest; invalid pairs are skipped. */
    @Synchronized
    fun loadAll(): List<DeviceDefinition> {
        if (!directory.isDirectory) return emptyList()
        val definitions = mutableListOf<DeviceDefinition>()
        directory.listFiles()
            ?.filter { file -> file.isFile && file.extension == GLB_EXTENSION && file.nameWithoutExtension.matches(SAFE_ID) }
            ?.sortedBy { it.name }
            ?.forEach { glbFile ->
                runCatching { loadDevice(glbFile) }.onSuccess { definitions += it }
            }
        return definitions
    }

    /** Reads bounded UTF-8 manifest text; parseManifest enforces the 64 Ki character limit. */
    fun readManifest(source: InputStream): String {
        val bytes = readBoundedBytes(
            source,
            MAX_MANIFEST_BYTES,
            "The selected manifest exceeds the ${MAX_MANIFEST_BYTES / 1024} KiB import limit.",
        )
        return String(bytes, StandardCharsets.UTF_8)
    }

    /** Deletes the stored pair for one device ID; returns whether any file was removed. */
    @Synchronized
    fun delete(id: String): Boolean {
        require(id.matches(SAFE_ID)) {
            "Device ID may only contain letters, numbers, hyphens and underscores."
        }
        val glb = deviceFile(id)
        val manifest = manifestFile(id)
        if (!glb.isFile && !manifest.isFile) return false
        if (glb.isFile && !glb.delete()) throw IOException("Could not delete the stored device asset.")
        if (manifest.isFile && !manifest.delete()) throw IOException("Could not delete the stored device manifest.")
        return true
    }

    private fun loadDevice(glbFile: File): DeviceDefinition {
        val manifestFile = manifestFile(glbFile.nameWithoutExtension)
        require(manifestFile.isFile) { "Device manifest is missing for ${glbFile.name}." }
        val manifestJson = runCatching { readManifest(manifestFile.inputStream()) }
            .getOrElse { throw IllegalArgumentException("Device manifest for ${glbFile.name} is unreadable.") }
        val bytes = readBoundedBytes(
            glbFile.inputStream(),
            GlbDeviceValidator.MAX_FILE_BYTES,
            "The stored device asset exceeds the 50 MiB limit.",
        )
        val manifest = GlbDeviceValidator.parseManifest(manifestJson)
        require(manifest.id == glbFile.nameWithoutExtension) {
            "Device manifest ID does not match its stored file name."
        }
        return GlbDeviceValidator.validate(bytes, manifest).deviceDefinition
    }

    private fun readBoundedBytes(source: InputStream, limit: Int, message: String): ByteArray {
        var data = ByteArray(8192)
        var size = 0
        while (true) {
            if (size > limit) throw IllegalArgumentException(message)
            if (size == data.size) {
                data = data.copyOf(minOf(limit + 1, maxOf(data.size * 2, data.size + 8192)))
            }
            val count = source.read(data, size, data.size - size)
            if (count < 0) return data.copyOf(size)
            size += count
        }
    }

    private fun deviceFile(id: String): File = File(directory, "$id.$GLB_EXTENSION")

    private fun manifestFile(id: String): File = File(directory, "$id.$MANIFEST_EXTENSION")

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IOException("Device file has no parent directory.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create local device storage.")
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

    private companion object {
        const val GLB_EXTENSION = "glb"
        const val MANIFEST_EXTENSION = "manifest.json"
        const val MAX_MANIFEST_BYTES = 256 * 1024
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,80}")
    }
}
