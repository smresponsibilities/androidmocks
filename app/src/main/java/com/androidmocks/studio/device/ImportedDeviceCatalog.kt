package com.androidmocks.studio.device

import java.util.Collections

/**
 * Pure Kotlin registry that merges the built-in devices with locally imported ones. Definitions are
 * treated as immutable snapshots; register returns a new catalog so Compose state stays stable.
 * The caller owns threading: mutate it on one thread (the UI state holder) only.
 */
class ImportedDeviceCatalog(
    imported: List<DeviceDefinition> = emptyList(),
) {
    private val importedDevices = imported.toList()

    val imported: List<DeviceDefinition>
        get() = Collections.unmodifiableList(importedDevices)

    fun all(): List<DeviceDefinition> = DeviceLibrary.builtIns() + importedDevices

    fun find(id: String): DeviceDefinition? = all().firstOrNull { it.id == id }

    /**
     * Registers one validated imported definition, replacing a previous import with the same ID.
     * Built-in IDs are reserved and the imported count is bounded by
     * [DeviceLibrary.MAX_IMPORTED_DEVICES].
     */
    fun register(definition: DeviceDefinition): ImportedDeviceCatalog {
        require(definition.imported) { "Only validated imported devices can be registered." }
        require(DeviceLibrary.find(definition.id) == null) {
            "The device ID collides with a built-in device."
        }
        val withoutSameId = importedDevices.filterNot { it.id == definition.id }
        require(withoutSameId.size < DeviceLibrary.MAX_IMPORTED_DEVICES) {
            "Up to ${DeviceLibrary.MAX_IMPORTED_DEVICES} imported devices are supported. Remove one first."
        }
        return ImportedDeviceCatalog(withoutSameId + definition)
    }

    /** Drops one imported definition by ID; built-ins are never removed. */
    fun remove(id: String): ImportedDeviceCatalog =
        ImportedDeviceCatalog(importedDevices.filterNot { it.id == id })
}
