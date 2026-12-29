package com.androidmocks.app

import android.app.Activity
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
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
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
    private data class PickResult(val status:Int,val uri:Uri?)
    private data class PickerControls(val owner:String,val window:Int,val save:AccessibilityNodeInfo?)
    private data class CancelSurface(val pickerOwner:String,val pickerWindow:Int,val activeWindow:Int,val inputMethodVisible:Boolean)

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
        fun inspectPicker(expected:String,root:AccessibilityNodeInfo?):PickerControls? {
            if(root==null) return null
            val owner=root.packageName?.toString()?.takeIf { it in allowed } ?: return null
            val pending=ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            var matchingTitles=0
            val buttons=ArrayList<AccessibilityNodeInfo>()
            var visited=0
            while(pending.isNotEmpty() && visited++<500) {
                val node=pending.removeFirst()
                if(node.windowId==root.windowId && node.packageName?.toString()==owner && node.isVisibleToUser) {
                    // Oreo and current AOSP DocumentsUI use the same framework title/Save IDs.
                    if(node.viewIdResourceName=="android:id/title" && node.isEditable && node.text?.toString()==expected)
                        matchingTitles++
                    if(node.viewIdResourceName=="android:id/button1" && node.isClickable && node.isEnabled)
                        buttons.add(node)
                }
                repeat(node.childCount) { node.getChild(it)?.let(pending::add) }
            }
            return if(matchingTitles==1 && pending.isEmpty()) PickerControls(owner,root.windowId,buttons.singleOrNull()) else null
        }
        fun saveButton(expected:String):AccessibilityNodeInfo? = inspectPicker(expected,automation.rootInActiveWindow)?.save
        fun awaitSave(name:String):AccessibilityNodeInfo {
            val until=SystemClock.elapsedRealtime()+20_000L
            do {
                saveButton(name)?.let { return it }
                SystemClock.sleep(100)
            } while(SystemClock.elapsedRealtime()<until)
            error("No unique current DocumentsUI filename and Save control; foreground=${foreground()}")
        }
        fun cancelSurface(name:String):CancelSurface? {
            val active=automation.rootInActiveWindow ?: return null
            val windows=automation.windows
            val ime=windows.filter { it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val picker=if(active.packageName?.toString() in allowed) active else {
                if(ime.none { it.id==active.windowId }) return null
                windows.singleOrNull { it.type==AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.root ?: return null
            }
            // Walk the same authorized window for its exact visible/editable
            // filename. Oreo intermittently misses its indexed view-ID lookup.
            // Save can be disabled while the directory loads but is still
            // mandatory for the separate positive CreateDocument check.
            val controls=inspectPicker(name,picker) ?: return null
            return CancelSurface(controls.owner,controls.window,active.windowId,
                ime.any { it.id==active.windowId || it.isActive || it.isFocused })
        }

        fun pressNativeBack() {
            val downAt=SystemClock.uptimeMillis()
            fun event(action:Int)=KeyEvent(downAt,SystemClock.uptimeMillis(),action,KeyEvent.KEYCODE_BACK,
                0,0,KeyCharacterMap.VIRTUAL_KEYBOARD,0,0,InputDevice.SOURCE_KEYBOARD)
            // UiAutomation supplies cross-application test input. Do not
            // request a production injection permission from our activity.
            assertTrue("The guest refused native Back down",automation.injectInputEvent(event(KeyEvent.ACTION_DOWN),true))
            assertTrue("The guest refused native Back up",automation.injectInputEvent(event(KeyEvent.ACTION_UP),true))
        }

        fun cancelFromPicker(name:String,receipt:CompletableFuture<PickResult>):PickResult {
            awaitSave(name)
            var lastBack:Long?=null
            var keyboardBacks=0
            var pickerBacks=0
            var verifiedSamples=0
            var rejectedSamples=0
            var changedTargets=0
            val deadline=SystemClock.elapsedRealtime()+12_000L
            while(!receipt.isDone && SystemClock.elapsedRealtime()<deadline) {
                val current=cancelSurface(name)
                val now=SystemClock.elapsedRealtime()
                if(current==null) rejectedSamples++ else verifiedSamples++
                if(current!=null && (lastBack?.let { now-it>=950L } ?: true)) {
                    val imeActive=current.inputMethodVisible
                    val budget=if(imeActive) keyboardBacks<3 else pickerBacks<3
                    // Two fresh samples must agree on the picker identity,
                    // title and active input window immediately before Back.
                    // A blind debounce between sparse AX samples was vetoing
                    // every real Oreo Back. No input on an ambiguous target.
                    if(budget && !receipt.isDone) {
                        if(cancelSurface(name)!=current) changedTargets++
                        else if(!receipt.isDone) {
                            pressNativeBack()
                            if(imeActive) keyboardBacks++ else pickerBacks++
                            lastBack=SystemClock.elapsedRealtime()
                        }
                    }
                }
                SystemClock.sleep(80L)
            }
            return try { receipt.get(8,TimeUnit.SECONDS) }
            catch(error:java.util.concurrent.TimeoutException) {
                throw AssertionError("No real DocumentsUI cancel result; pickerBacks=$pickerBacks IMEBacks=$keyboardBacks " +
                    "verifiedSamples=$verifiedSamples rejectedSamples=$rejectedSamples changedTargets=$changedTargets foreground=${foreground()}",error)
            }
        }

        fun openPicker(scenario:ActivityScenario<MainActivity>,name:String):Pair<ActivityResultLauncher<String>,CompletableFuture<PickResult>> {
            val receipt=CompletableFuture<PickResult>()
            lateinit var picker:ActivityResultLauncher<String>
            scenario.onActivity { activity ->
                val create=ActivityResultContracts.CreateDocument("image/png")
                val contract=object:ActivityResultContract<String,PickResult>() {
                    override fun createIntent(context:Context,input:String):Intent =
                        create.createIntent(context,input).putExtra(DocumentsContract.EXTRA_INITIAL_URI,destination)
                    override fun parseResult(resultCode:Int,intent:Intent?):PickResult =
                        PickResult(resultCode,intent?.data)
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
                val cancelledResult=cancelFromPicker(cancelName,cancelled)
                assertEquals("Android must return RESULT_CANCELED",Activity.RESULT_CANCELED,cancelledResult.status)
                assertNull("A cancelled document must not return any URI",cancelledResult.uri)
                scenario.onActivity { retired.unregister() }
                val (active,confirmed)=openPicker(scenario,proofName)
                assertTrue(awaitSave(proofName).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val saved=confirmed.get(15,TimeUnit.SECONDS)
                assertEquals(Activity.RESULT_OK,saved.status)
                val item=checkNotNull(saved.uri)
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
