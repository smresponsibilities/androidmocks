package com.androidmocks.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DescriptorDeviceClassTest {
    @Test fun categoriesAreFixedAndUnknownPathsAreNotReturned() {
        val cases = mapOf(
            "/dev/null" to "standard_device",
            "/dev/binderfs/private-instance" to "binder",
            "/dev/ashmem (deleted)" to "ashmem",
            "/dev/dma_heap/system" to "dma_allocator",
            "/dev/dri/renderD128" to "gpu_device",
            "/dev/kgsl-3d0" to "gpu_device",
            "/dev/goldfish_pipe" to "emulator_pipe",
            "/dev/goldfish_pipe_dprctd" to "emulator_pipe",
            "/dev/goldfish_address_space" to "emulator_address_space",
            "/dev/goldfish_sync" to "emulator_sync",
            "/dev/vport0p1" to "emulator_port",
            "/dev/graphics/fb0" to "graphics_device",
            "/dev/sw_sync" to "sync_device",
            "/dev/private-path-123" to "other_device",
        )
        cases.forEach { (target, label) -> assertEquals(label, classifyDeviceTarget(target)) }
    }

    @Test fun rejectsNonDeviceTargets() {
        assertThrows(IllegalArgumentException::class.java) { classifyDeviceTarget("/data/private") }
    }
}
