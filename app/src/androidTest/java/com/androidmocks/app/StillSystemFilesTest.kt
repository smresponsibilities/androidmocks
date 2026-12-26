package com.androidmocks.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit


/** Tests the OS picker, activity result and scoped grant, not Studio's Compose save button. */
@RunWith(AndroidJUnit4::class)
class StillSystemFilesTest {
    @Test fun systemFilesCancelAndScopedCreateNeverOverwriteTheReturnedDocument() {
        check(Build.VERSION.SDK_INT==26 || Build.VERSION.SDK_INT==36) {
            "Native DocumentsUI gate uses an isolated API 26 or 36 guest"
        }
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val automation=instrumentation.uiAutomation
        val previousFlags=automation.serviceInfo.flags
        val resolver=context.contentResolver
        val launch=Intent(context,MainActivity::class.java).putExtra("fixture_diagnostics",true)
        val proofName="androidmocks-files-${UUID.randomUUID()}.png"
        val cancelName="androidmocks-cancel-${UUID.randomUUID()}.png"
        val allowed=setOf("com.android.documentsui","com.google.android.documentsui")
        val destination=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Download")
        val original=filesFixturePng(Color.CYAN)
        fun foreground()=automation.rootInActiveWindow?.packageName?.toString()
        fun saveButton(expected:String):AccessibilityNodeInfo? {
            val root=automation.rootInActiveWindow ?: return null
            val owner=root.packageName?.toString()
            if(owner !in allowed) return null
            val pending=ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            var matchingTitles=0
            val buttons=ArrayList<AccessibilityNodeInfo>()
            var visited=0
            while(pending.isNotEmpty() && visited++<500) {
                val node=pending.removeFirst()
                if(node.packageName?.toString()==owner && node.isVisibleToUser) {
                    // Oreo and current AOSP DocumentsUI use the same framework title/Save IDs.
                    if(node.viewIdResourceName=="android:id/title" && node.isEditable && node.text?.toString()==expected)
                        matchingTitles++
                    if(node.viewIdResourceName=="android:id/button1" && node.isClickable && node.isEnabled)
                        buttons.add(node)
                }
                repeat(node.childCount) { node.getChild(it)?.let(pending::add) }
            }
            return if(matchingTitles==1 && pending.isEmpty()) buttons.singleOrNull() else null
        }
        fun awaitSave(name:String):AccessibilityNodeInfo {
            val until=SystemClock.elapsedRealtime()+20_000L
            do {
                saveButton(name)?.let { return it }
                SystemClock.sleep(100)
            } while(SystemClock.elapsedRealtime()<until)
            error("No unique current DocumentsUI filename and Save control; foreground=${foreground()}")
        }
        fun openPicker(scenario:ActivityScenario<MainActivity>,name:String):Pair<ActivityResultLauncher<String>,CompletableFuture<Uri?>> {
            val receipt=CompletableFuture<Uri?>()
            lateinit var picker:ActivityResultLauncher<String>
            scenario.onActivity { activity ->
                val contract=object:ActivityResultContracts.CreateDocument("image/png") {
                    override fun createIntent(context:Context,input:String):Intent =
                        super.createIntent(context,input).putExtra(DocumentsContract.EXTRA_INITIAL_URI,destination)
                }
                picker=activity.activityResultRegistry.register("files-test-${UUID.randomUUID()}",contract) {
                    receipt.complete(it)
                }
                picker.launch(name)
            }
            return picker to receipt
        }
        automation.serviceInfo=automation.serviceInfo.apply {
            flags=previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        try {
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                val (retired,cancelled)=openPicker(scenario,cancelName)
                awaitSave(cancelName)
                val cancelDeadline=SystemClock.elapsedRealtime()+10_000L
                var backs=0
                while(!cancelled.isDone && backs<3 && SystemClock.elapsedRealtime()<cancelDeadline) {
                    if(foreground() in allowed) {
                        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                        backs++
                        SystemClock.sleep(500L)
                    } else SystemClock.sleep(100L)
                }
                assertNull("Android did not cancel its DocumentsUI result",cancelled.get(10,TimeUnit.SECONDS))
                scenario.onActivity { retired.unregister() }
                val (active,confirmed)=openPicker(scenario,proofName)
                assertTrue(awaitSave(proofName).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val item=checkNotNull(confirmed.get(15,TimeUnit.SECONDS))
                scenario.onActivity { active.unregister() }
                assertTrue(DocumentsContract.isDocumentUri(context,item))
                val flags=Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                assertEquals(PackageManager.PERMISSION_GRANTED,context.checkUriPermission(item,Process.myPid(),Process.myUid(),flags))
                checkNotNull(resolver.query(item,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(proofName,it.getString(0))
                    assertFalse(it.moveToNext())
                }
                try {
                    assertEquals(StillPublication.Result.VERIFIED,StillPng.writeDocument(context,item,original))
                    assertEquals(StillPublication.Result.DOCUMENT_EXISTING,StillPng.writeDocument(context,item,filesFixturePng(Color.MAGENTA)))
                    checkNotNull(resolver.openInputStream(item)).use { reader ->
                        val result=ByteArray(original.size) { reader.read().also { value -> assertTrue(value>=0) }.toByte() }
                        assertArrayEquals(original,result)
                        assertEquals(-1,reader.read())
                    }
                } finally {
                    // The one verified synthetic URI is still granted until this Activity finishes.
                    assertTrue(DocumentsContract.deleteDocument(resolver,item))
                }
            }
        } finally {
            automation.serviceInfo=automation.serviceInfo.apply { flags=previousFlags }
        }
    }

}
