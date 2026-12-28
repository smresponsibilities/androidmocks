package com.androidmocks.app

import android.app.UiAutomation
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Native guest input. Match one fresh, full-size Android control in the active
 * Studio window before sending touch input; there is no guessed-coordinate fallback.
 */
internal class VerifiedStudioTouch(private val ui:UiAutomation,private val context:Context) {
    private val studioPackage get()=context.packageName
    private data class CompactTapTarget(val windowId:Int,val bounds:Rect)
    data class TouchReceipt(val atMs:Long,val windowId:Int)

    /** A real screen touch in the exact labelled Android action, not a click
     * on a stale virtual node or coordinates inferred from the screenshot.
     */
    private fun target(id:Int,tag:String):CompactTapTarget {
        val label=context.getString(id)
        val minimum=kotlin.math.ceil(48*context.resources.displayMetrics.density).toInt()
        var last="no foreground Studio window"
        fun tagged(node:AccessibilityNodeInfo):Boolean=node.viewIdResourceName?.substringAfterLast('/')==tag
        fun inspect():CompactTapTarget? {
            val owner=foregroundStudioRoots().singleOrNull() ?: run { last="no unique foreground Studio window"; return null }
            val rootBounds=Rect().also(owner::getBoundsInScreen)
            val nodes=nodesIn(listOf(owner))
            val matches=nodes.filter(::tagged)
            val candidate=matches.singleOrNull() ?: run {
                last="tagged=${matches.size} matchingLabel=${nodes.count { labelMatches(it,label) }}"
                return null
            }
            if(!candidate.refresh() || !tagged(candidate)) {
                last="obsolete tagged node"
                return null
            }
            val bounds=Rect().also(candidate::getBoundsInScreen)
            val directLabel=labelMatches(candidate,label)
            val labelled=directLabel || nodesIn(listOf(candidate)).take(12).any {
                it.windowId==owner.windowId && it.isVisibleToUser && labelMatches(it,label)
            }
            val canClick=candidate.actionList.any { it.id==AccessibilityNodeInfo.ACTION_CLICK }
            val contained=rootBounds.contains(bounds)
            last="labelled=$labelled directLabel=$directLabel visible=${candidate.isVisibleToUser} " +
                "enabled=${candidate.isEnabled} clickable=${candidate.isClickable} clickAction=$canClick " +
                "inForegroundBounds=$contained widthPx=${bounds.width()} heightPx=${bounds.height()} minimumPx=$minimum"
            if(candidate.windowId!=owner.windowId || candidate.packageName?.toString()!=studioPackage ||
                !contained || !labelled || !candidate.isVisibleToUser || !candidate.isEnabled ||
                !candidate.isClickable || !canClick || bounds.width()<minimum || bounds.height()<minimum) return null
            return CompactTapTarget(owner.windowId,bounds)
        }

        var previous:CompactTapTarget?=null
        var lastClear=Long.MIN_VALUE
        val deadline=SystemClock.elapsedRealtime()+22_000L
        do {
            // Compose replaces whole controls during authoring and animates
            // platform dialogs. Never reuse an outgoing node or touch while its bounds move.
            val now=SystemClock.elapsedRealtime()
            if(Build.VERSION.SDK_INT>=33 && (lastClear==Long.MIN_VALUE || now-lastClear>=400)) {
                ui.clearCache()
                lastClear=now
            }
            val current=inspect()
            if(current!=null && current==previous && inspect()==current) {
                val final=inspect()
                if(final==current) return current
                // No input was sent. Re-attest all requirements in the original
                // deadline, rather than touching stale bounds or replaying a press.
                last="control moved before input: previous=${current.bounds} current=${final?.bounds}"
                previous=final
            } else previous=current
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)

        throw AssertionError("Compact action '$label' ($tag) not attested: $last")
    }

    fun assertActionable(id:Int,tag:String) { target(id,tag) }

    /** Used only after a positive, fresh assertion established this window. */
    fun assertAbsent(tag:String) {
        if(Build.VERSION.SDK_INT>=33) ui.clearCache()
        val owner=checkNotNull(foregroundStudioRoots().singleOrNull())
        assertTrue("Unexpected foreground action '$tag'",nodesIn(listOf(owner)).none {
            it.viewIdResourceName?.substringAfterLast('/')==tag && it.refresh() && it.isVisibleToUser
        })
    }

    /** Read the visible UI from a fresh tagged node after a successful gesture.
     * The foreground canvas can visibly change before Android's cached virtual
     * descendants update. An internal renderer getter is not a display assertion.
     */
    fun awaitVisibleLabel(tag:String,label:String,windowId:Int?=null,selectedTab:Boolean=false) {
        var last="no foreground Studio window"
        var lastClear=Long.MIN_VALUE
        val deadline=SystemClock.elapsedRealtime()+22_000L
        do {
            val now=SystemClock.elapsedRealtime()
            if(Build.VERSION.SDK_INT>=33 && (lastClear==Long.MIN_VALUE || now-lastClear>=400L)) {
                ui.clearCache()
                lastClear=now
            }
            val owner=foregroundStudioRoots().singleOrNull()
            if(owner!=null && (windowId==null || owner.windowId==windowId)) {
                val nodes=nodesIn(listOf(owner)).filter { it.viewIdResourceName?.substringAfterLast('/')==tag }
                val current=nodes.singleOrNull()
                val fresh=current?.refresh()==true
                val sameOwner=current!=null && fresh && current.windowId==owner.windowId &&
                    current.packageName?.toString()==studioPackage &&
                    current.viewIdResourceName?.substringAfterLast('/')==tag
                val visible=sameOwner && current?.isVisibleToUser==true
                // A selected Material tab does not have a Click action. Read
                // selection on the exact tagged tab and its visible label, not
                // an action or text from another control/window.
                val selected=!selectedTab || current?.isSelected==true
                val exact=fresh && current?.let { node ->
                    labelMatches(node,label) || selectedTab && nodesIn(listOf(node)).take(12).any {
                        it.windowId==owner.windowId && it.packageName?.toString()==studioPackage &&
                            it.isVisibleToUser && labelMatches(it,label)
                    }
                }==true
                last="tagged=${nodes.size} refreshed=$fresh owner=$sameOwner visible=$visible exactLabel=$exact selected=$selected"
                if(visible && exact && selected) return
            } else last="no matching foreground Studio window"
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        throw AssertionError("Compact Studio state '$tag' did not expose the expected visible label: $last")
    }

    /** Enter a synthetic name through Android's actual editable virtual node. */
    fun enterProjectName(value:String) {
        val tag=StudioActionId.PROJECT_NAME
        val action=AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id
        val arguments=android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
        }
        val deadline=SystemClock.elapsedRealtime()+8_000L
        do {
            val owner=foregroundStudioRoots().singleOrNull()
            val field=owner?.let { root -> nodesIn(listOf(root)).singleOrNull {
                it.viewIdResourceName?.substringAfterLast('/')==tag
            } }
            if(owner!=null && field!=null && field.refresh() && field.isVisibleToUser && field.isEnabled &&
                field.isEditable && field.windowId==owner.windowId && field.packageName?.toString()==studioPackage &&
                field.viewIdResourceName?.substringAfterLast('/')==tag && field.actionList.any { it.id==action }) {
                assertTrue("Project name did not accept the real accessibility input",field.performAction(action,arguments))
                awaitVisibleLabel(tag,value,windowId=owner.windowId)
                return
            }
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        throw AssertionError("No editable name in the foreground Studio project form")
    }

    fun tap(id:Int,tag:String):Long=tapInWindow(id,tag).atMs

    fun tapInWindow(id:Int,tag:String,windowId:Int?=null):TouchReceipt {
        val target=target(id,tag)
        if(windowId!=null) assertEquals("Export review must keep the original input window: $tag",windowId,target.windowId)
        val minimum=kotlin.math.ceil(48*context.resources.displayMetrics.density).toInt()
        assertTrue("Touch window lost foreground: $tag",foregroundStudioRoots().any { it.windowId==target.windowId })
        val started=SystemClock.uptimeMillis()
        val observed=SystemClock.elapsedRealtime()
        fun inject(kind:Int):Boolean {
            val e=MotionEvent.obtain(started,SystemClock.uptimeMillis(),kind,
                target.bounds.exactCenterX(),target.bounds.exactCenterY(),0).apply {
                source=InputDevice.SOURCE_TOUCHSCREEN
            }
            return try { ui.injectInputEvent(e,true) } finally { e.recycle() }
        }
        assertTrue("Touch down rejected by Android: $tag",inject(MotionEvent.ACTION_DOWN))
        var released=false
        try {
            SystemClock.sleep(32)
            released=inject(MotionEvent.ACTION_UP)
            assertTrue("Touch up rejected by Android: $tag",released)
        } finally { if(!released) inject(MotionEvent.ACTION_CANCEL) }
        Log.i("AndroidMocksPickerProbe","compactTouch=$tag widthPx=${target.bounds.width()} heightPx=${target.bounds.height()} minimumPx=$minimum")
        return TouchReceipt(observed,target.windowId)
    }

    private fun labelMatches(node:AccessibilityNodeInfo,label:String):Boolean =
        node.text?.toString()==label || node.contentDescription?.toString()==label

    private fun foregroundStudioRoots():List<AccessibilityNodeInfo> {
        val active=ui.rootInActiveWindow
        if(active!=null) return listOf(active).filter { it.packageName?.toString()==studioPackage }
        return ui.windows.filter { it.isActive || it.isFocused }.mapNotNull { it.root }.filter {
            it.packageName?.toString()==studioPackage
        }.distinctBy { it.windowId }.takeIf { it.size==1 }.orEmpty()
    }

    private fun nodesIn(roots:List<AccessibilityNodeInfo>):List<AccessibilityNodeInfo> {
        val pending=ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach(pending::add)
        val result=ArrayList<AccessibilityNodeInfo>()
        while(pending.isNotEmpty() && result.size<600) {
            val node=pending.removeFirst()
            result.add(node)
            repeat(node.childCount) { node.getChild(it)?.let(pending::add) }
        }
        return result
    }
}
