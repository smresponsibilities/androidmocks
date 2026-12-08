package com.androidmocks.app

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Local, read-only snapshot. Never includes raw FD targets, project names,
 * account identifiers, media, hardware serials or network requests.
 * A snapshot is not proof of native rendering, encoder execution or leak absence.
 */
internal object DeviceDiagnostics {
    data class Snapshot(
        val sdk: Int,
        val pageBytes: Long?,
        val fdCount: Int?,
        val nativeHeapBytes: Long?,
        val availableBytes: Long?,
        val thermalStatus: Int?,
        val advertisedAvcProfiles: Int?,
        val totalAvcProfiles: Int
    )

    private inline fun <T> measure(block: () -> T): T? =
        try { block() } catch (_: Exception) { null }

    /** Call off the UI thread; codec enumeration can query platform services. */
    fun collect(context: Context): Snapshot {
        val outputs = VideoProfileAvailability.outputs
        return Snapshot(
            sdk = Build.VERSION.SDK_INT,
            pageBytes = measure { Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0 } },
            fdCount = measure { File("/proc/self/fd").list()?.size },
            nativeHeapBytes = measure { Debug.getNativeHeapAllocatedSize().takeIf { it >= 0 } },
            availableBytes = measure { StatFs(context.filesDir.absolutePath).availableBytes },
            thermalStatus = if (Build.VERSION.SDK_INT >= 29) measure {
                context.getSystemService(PowerManager::class.java)?.currentThermalStatus
            } else null,
            advertisedAvcProfiles = measure {
                outputs.count { AvcExportCapabilities.candidates(it).isNotEmpty() }
            },
            totalAvcProfiles = outputs.size
        )
    }
}
