package com.androidmocks.app

/** Fixed labels only: no raw descriptor target or arbitrary path is returned or logged. */
internal fun classifyDeviceTarget(rawTarget: String): String {
    require(rawTarget.startsWith("/dev/"))
    val target = rawTarget.removeSuffix(" (deleted)")
    return when {
        target in setOf("/dev/null", "/dev/zero", "/dev/random", "/dev/urandom") -> "standard_device"
        target in setOf("/dev/binder", "/dev/hwbinder", "/dev/vndbinder") ||
            target.startsWith("/dev/binderfs/") -> "binder"
        target == "/dev/ashmem" || target.startsWith("/dev/ashmem/") -> "ashmem"
        target == "/dev/ion" || target.startsWith("/dev/dma_heap/") -> "dma_allocator"
        target == "/dev/kgsl-3d0" || target.startsWith("/dev/dri/") ||
            target.startsWith("/dev/mali") -> "gpu_device"
        target in setOf("/dev/goldfish_pipe", "/dev/goldfish_pipe_dprctd", "/dev/qemu_pipe") -> "emulator_pipe"
        target == "/dev/goldfish_address_space" -> "emulator_address_space"
        target == "/dev/goldfish_sync" -> "emulator_sync"
        target.startsWith("/dev/vport") || target.startsWith("/dev/virtio-ports/") -> "emulator_port"
        target.startsWith("/dev/graphics/") -> "graphics_device"
        target == "/dev/sw_sync" || target == "/dev/sync" -> "sync_device"
        else -> "other_device"
    }
}

/** Separate fixed buckets; the existing aggregate classifier remains unchanged. */
internal fun classifyEmulatorPipeTarget(target: String): String? = when (target.removeSuffix(" (deleted)")) {
    "/dev/goldfish_pipe" -> "pipe_goldfish"
    "/dev/goldfish_pipe_dprctd" -> "pipe_goldfish_dprctd"
    "/dev/qemu_pipe" -> "pipe_qemu"
    else -> null
}
