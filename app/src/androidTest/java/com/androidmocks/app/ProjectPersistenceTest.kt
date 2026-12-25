package com.androidmocks.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Actual Android JSON and disk transactions, without loading Studio's renderer. */
@RunWith(AndroidJUnit4::class)
class ProjectPersistenceTest {
    @Test fun schemaSixMigratesAndRecoversExportPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir,"schema-six-"+UUID.randomUUID())
        try { checkProjectJson(root) } finally { root.deleteRecursively() }
    }
}
