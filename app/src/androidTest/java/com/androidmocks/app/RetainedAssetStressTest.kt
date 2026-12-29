package com.androidmocks.app

import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

/** Isolated asset load/upload/destroy stress; no frame presentation or screen texture claim. */
@RunWith(AndroidJUnit4::class)
class RetainedAssetStressTest {
    @Test fun fiftyGlbReloadsOnOneEngine() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bytes = context.assets.open("fixture.glb").use { it.readBytes() }
        check(bytes.size in 1..20_000)
        val dir = File(context.cacheDir, "retained-asset-stress")
        check(!dir.exists() || dir.deleteRecursively())
        check(dir.mkdirs())
        val csv = File(dir, "samples.csv")
        csv.writeText("cycle,phase,pid,elapsed_ms,fd,pipe,entities,native_heap_bytes,pss_kib,loaded_entities\n")
        val pid = Process.myPid()
        val start = SystemClock.elapsedRealtime()
        fun snapshot(cycle: Int, phase: String, loaded: Int): Int {
            check(pid == Process.myPid())
            var fd = 0
            var pipe = 0
            for (name in requireNotNull(File("/proc/self/fd").list())) {
                val target = try { Os.readlink("/proc/self/fd/$name") }
                    catch (e: ErrnoException) { if (e.errno == OsConstants.ENOENT) continue else throw e }
                fd++
                if (target.startsWith("/dev/") && classifyDeviceTarget(target) == "emulator_pipe") pipe++
            }
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            var entities = 0
            instrumentation.runOnMainSync { entities = EntityManager.get().entityCount }
            csv.appendText(listOf(cycle, phase, pid, SystemClock.elapsedRealtime() - start,
                fd, pipe, entities, Debug.getNativeHeapAllocatedSize(), info.totalPss, loaded).joinToString(",") + "\n")
            if (cycle % 10 == 0 || phase != "cycle") {
                val descriptor = instrumentation.uiAutomation.executeShellCommand("dumpsys meminfo -d $pid")
                val raw = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.reader().readText() }
                check(raw.isNotBlank())
                File(dir, "meminfo-$phase-$cycle.txt").writeText(raw)
            }
            return fd
        }
        lateinit var engine: Engine
        lateinit var scene: com.google.android.filament.Scene
        lateinit var provider: UbershaderProvider
        lateinit var loader: AssetLoader
        lateinit var resources: ResourceLoader
        var baselineEntities = 0
        instrumentation.runOnMainSync { Filament.init(); Gltfio.init() }
        val before = snapshot(-1, "before", 0)
        // A failed JNI operation aborts the isolated test rather than blindly destroying unknown state.
        instrumentation.runOnMainSync {
            engine = Engine.create(Engine.Backend.OPENGL)
            scene = engine.createScene()
            provider = UbershaderProvider(engine)
            loader = AssetLoader(engine, provider, EntityManager.get())
            resources = ResourceLoader(engine)
            baselineEntities = EntityManager.get().entityCount
        }
        val baseline = snapshot(0, "baseline", 0)
        for (cycle in 1..50) {
            check(SystemClock.elapsedRealtime() - start < 180_000) { "Asset stress time budget" }
            var loaded = 0
            instrumentation.runOnMainSync {
                val asset = requireNotNull(loader.createAsset(ByteBuffer.wrap(bytes)))
                resources.loadResources(asset)
                asset.releaseSourceData()
                val entities = asset.entities
                check(entities.isNotEmpty())
                scene.addEntities(entities)
                engine.flushAndWait()
                loaded = EntityManager.get().entityCount - baselineEntities
                check(loaded > 0)
                scene.removeEntities(entities)
                engine.flushAndWait()
                loader.destroyAsset(asset)
                engine.flushAndWait()
                check(EntityManager.get().entityCount == baselineEntities) { "Retained entity at $cycle" }
            }
            check(snapshot(cycle, "cycle", loaded) <= baseline + 40) { "FD safety ceiling" }
        }
        instrumentation.runOnMainSync {
            resources.destroy()
            loader.destroy()
            provider.destroyMaterials()
            provider.destroy()
            engine.destroyScene(scene)
            engine.flushAndWait()
            engine.destroy()
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(5_000)
        check(snapshot(51, "tail", 0) <= before + 40)
        File(dir, "completed.txt").writeText("$pid,50\n")
    }
}
