package com.androidmocks.model

import java.text.Normalizer
import java.util.Collections
import java.util.Locale

/** Project-local camera bookmarks. No media references, timestamps or renderer handles. */
data class SavedPose(val name: String, val rig: CameraRig) {
    init { require(PoseShelf.canonicalName(name) == name) { "Invalid saved pose name" } }
}

class PoseShelf private constructor(poses: List<SavedPose>) {
    val entries: List<SavedPose> = Collections.unmodifiableList(ArrayList(poses))
    init {
        require(entries.size <= LIMIT)
        require(entries.map { key(it.name) }.distinct().size == entries.size)
    }

    fun canSave(raw: String): Boolean {
        val name = canonicalName(raw) ?: return false
        return entries.size < LIMIT && entries.none { key(it.name) == key(name) }
    }
    fun save(raw: String, rig: CameraRig): PoseShelf {
        require(canSave(raw))
        return PoseShelf(entries + SavedPose(requireNotNull(canonicalName(raw)), rig))
    }
    fun remove(name: String): PoseShelf {
        val remaining = entries.filterNot { it.name == name }
        return if (remaining.size == entries.size) this else PoseShelf(remaining)
    }

    override fun equals(other: Any?): Boolean = other is PoseShelf && other.entries == entries
    override fun hashCode(): Int = entries.hashCode()

    companion object {
        const val LIMIT = 8
        const val NAME_LIMIT = 32
        val Empty = PoseShelf(emptyList())
        fun restore(poses: List<SavedPose>) = PoseShelf(poses)
        private fun key(name: String) = name.lowercase(Locale.ROOT)
        fun canonicalName(raw: String): String? {
            if (raw.length > NAME_LIMIT * 4) return null
            val name = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC)
            if (name.codePointCount(0, name.length) !in 1..NAME_LIMIT) return null
            var index = 0
            while (index < name.length) {
                val cp = name.codePointAt(index)
                when (Character.getType(cp)) {
                    Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
                    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> return null
                }
                index += Character.charCount(cp)
            }
            return name
        }
    }
}

/** Reuse the saved framing on the current device. Only distance may be clamped. */
fun Scene.recallPose(name: String): Scene {
    val saved = poses.entries.find { it.name == name } ?: return this
    return withStudioRig(device.bound(saved.rig))
}
