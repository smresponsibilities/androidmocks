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
import android.view.accessibility.AccessibilityWindowInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Native guest input. Match one fresh, full-size Android control in the active
 * Studio window before sending touch input; there is no guessed-coordinate fallback.
 */
internal class VerifiedStudioTouch(private val ui:UiAutomation,private val context:Context) {
    private val studioPackage get()=context.packageName
    private data class CompactTapTarget(val windowId:Int,val bounds:Rect,val imeTop:Int?=null)
    data class TouchReceipt(val atMs:Long,val windowId:Int)

    /** A real screen touch in the exact labelled Android action, not a click
     * on a stale virtual node or coordinates inferred from the screenshot.
     */
    private fun target(id:Int,tag:String,imeRequired:Boolean=false,expectEnabled:Boolean=true,
        requireImeGone:Boolean=false):CompactTapTarget {
        val label=context.getString(id)
        val minimum=kotlin.math.ceil(48*context.resources.displayMetrics.density).toInt()
        var last="no foreground Studio window"
        fun tagged(node:AccessibilityNodeInfo):Boolean=node.viewIdResourceName?.substringAfterLast('/')==tag
        fun inspect():CompactTapTarget? {
            val owner=foregroundStudioRoots(allowImeFocus=imeRequired).singleOrNull() ?: run {
                last="no unique foreground Studio window"
                return null
            }
            val rootBounds=Rect().also(owner::getBoundsInScreen)
            val nodes=nodesIn(listOf(owner))
            val matches=nodes.filter(::tagged)
            // A cached descendant is not an action. Require exactly one
            // fresh, visible, same-window candidate; still fail for two live
            // controls regardless of their bounds, labels or enabled state.
            val fresh=matches.filter { it.refresh() && tagged(it) }
            val owned=fresh.filter { it.windowId==owner.windowId && it.packageName?.toString()==studioPackage }
            val eligible=owned.filter { it.isVisibleToUser }.distinct()
            val candidate=eligible.singleOrNull() ?: run {
                last="tagged=${matches.size} fresh=${fresh.size} owned=${owned.size} " +
                    "liveOwnedVisible=${eligible.size} matchingLabel=${nodes.count { labelMatches(it,label) }}"
                return null
            }
            val bounds=Rect().also(candidate::getBoundsInScreen)
            val directLabel=labelMatches(candidate,label)
            val labelled=directLabel || nodesIn(listOf(candidate)).take(12).any {
                it.windowId==owner.windowId && it.isVisibleToUser && labelMatches(it,label)
            }
            val canClick=candidate.actionList.any { it.id==AccessibilityNodeInfo.ACTION_CLICK }
            val contained=rootBounds.contains(bounds)
            val ime=keyboardBounds()
            // An old IME can still cover a normal button during window handoff,
            // even when Android reports the Studio dialog as the active window.
            val aboveKeyboard=if(imeRequired) ime!=null && bounds.bottom<=ime.top
                else ime==null || !requireImeGone && !Rect.intersects(ime,bounds)
            last="labelled=$labelled directLabel=$directLabel visible=${candidate.isVisibleToUser} " +
                "enabled=${candidate.isEnabled} clickable=${candidate.isClickable} clickAction=$canClick " +
                "inForegroundBounds=$contained widthPx=${bounds.width()} heightPx=${bounds.height()} " +
                "minimumPx=$minimum imeTop=${ime?.top} aboveKeyboard=$aboveKeyboard"
            if(candidate.windowId!=owner.windowId || candidate.packageName?.toString()!=studioPackage ||
                !contained || !labelled || !candidate.isVisibleToUser || candidate.isEnabled!=expectEnabled ||
                expectEnabled && (!candidate.isClickable || !canClick) ||
                !aboveKeyboard || bounds.width()<minimum || bounds.height()<minimum) return null
            return CompactTapTarget(owner.windowId,bounds,ime?.top?.takeIf { imeRequired })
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
    fun assertDisabled(id:Int,tag:String,windowId:Int?=null,requireImeGone:Boolean=false) {
        val candidate=target(id,tag,expectEnabled=false,requireImeGone=requireImeGone)
        if(windowId!=null) assertEquals("Disabled confirmation must still be in its original dialog",windowId,candidate.windowId)
    }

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
    fun awaitRecoveryLabel(label:String) =
        awaitVisibleLabel(StudioActionId.PROJECT_RECOVERY_COPY,label,ownedVisibleChild=true)

    fun awaitVisibleLabel(tag:String,label:String,windowId:Int?=null,selectedTab:Boolean=false,
        ownedVisibleChild:Boolean=false,allowImeFocus:Boolean=false,requireImeGone:Boolean=false) {
        var last="no foreground Studio window"
        var lastClear=Long.MIN_VALUE
        val deadline=SystemClock.elapsedRealtime()+22_000L
        do {
            val now=SystemClock.elapsedRealtime()
            if(Build.VERSION.SDK_INT>=33 && (lastClear==Long.MIN_VALUE || now-lastClear>=400L)) {
                ui.clearCache()
                lastClear=now
            }
            val owner=foregroundStudioRoots(allowImeFocus).singleOrNull()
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
                    labelMatches(node,label) || (selectedTab || ownedVisibleChild) && nodesIn(listOf(node)).drop(1).take(11).any {
                        it.windowId==owner.windowId && it.packageName?.toString()==studioPackage &&
                            it.refresh() && it.isVisibleToUser && labelMatches(it,label)
                    }
                }==true
                val imeGone=!requireImeGone || keyboardBounds()==null
                last="tagged=${nodes.size} refreshed=$fresh owner=$sameOwner visible=$visible exactLabel=$exact " +
                    "selected=$selected imeGone=$imeGone"
                if(visible && exact && selected && imeGone) return
            } else last="no matching foreground Studio window"
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        val witness=if(tag==StudioActionId.PROJECT_COPY_SAVED) "; ${recoveryWindowWitness(windowId)}" else ""
        throw AssertionError("Compact Studio state '$tag' did not expose the expected visible label: $last$witness")
    }

    /** The activity is checked separately by ActivityScenario; an old dialog or
     * a keyboard covering it must not attest the restored editor's input window. */
    fun studioEditorWindowReady(closedDialogId:Int?):Boolean {
        val active=ui.rootInActiveWindow ?: return false
        if(active.packageName?.toString()!=studioPackage || keyboardBounds()!=null) return false
        val windows=ui.windows
        val owner=windows.singleOrNull { it.id==active.windowId && it.type==AccessibilityWindowInfo.TYPE_APPLICATION }
            ?: return false
        if(!owner.isActive || !owner.isFocused || closedDialogId!=null && windows.any { it.id==closedDialogId })
            return false
        return nodesIn(listOf(active)).none {
            it.isVisibleToUser && it.viewIdResourceName?.substringAfterLast('/')==StudioActionId.PROJECT_NAME
        }
    }

    /** One failure snapshot. Only fixed field names, capped counts and booleans:
     * never serialize window/node text, descriptions, IDs, coordinates, or other app names. */
    fun recoveryWindowWitness(expectedWindowId:Int?=null):String {
        val windows=ui.windows.take(8)
        val active=ui.rootInActiveWindow
        val applicationWindows=windows.filter { it.type==AccessibilityWindowInfo.TYPE_APPLICATION }
        val focusedApplication=applicationWindows.singleOrNull { it.isFocused }
        val studio=active?.takeIf { it.packageName?.toString()==studioPackage }
            ?: focusedApplication?.root?.takeIf { it.packageName?.toString()==studioPackage }
        val nodes=studio?.let { nodesIn(listOf(it)) }.orEmpty()
        fun hasVisible(tag:String)=nodes.any {
            it.viewIdResourceName?.substringAfterLast('/')==tag && it.isVisibleToUser
        }
        val activeKind=when(active?.packageName?.toString()) {
            null -> "none"
            studioPackage -> "studio"
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.packageName -> "test"
            "android", "com.android.systemui" -> "system"
            else -> "external"
        }
        return "recoveryWindow{inspected=${windows.size} apps=${applicationWindows.size} activeKind=$activeKind " +
            "studioActive=${active?.packageName?.toString()==studioPackage} " +
            "studioFocused=${focusedApplication?.root?.packageName?.toString()==studioPackage} " +
            "expectedWindowActive=${expectedWindowId!=null && active?.windowId==expectedWindowId} " +
            "imeVisible=${keyboardBounds()!=null} " +
            "fieldVisible=${hasVisible(StudioActionId.PROJECT_NAME)} " +
            "confirmVisible=${hasVisible(StudioActionId.CREATE_PROJECT)} " +
            "receiptVisible=${hasVisible(StudioActionId.PROJECT_COPY_SAVED)} " +
            "openVisible=${hasVisible(StudioActionId.OPEN_SAVED_COPY)}}"
    }

    private fun inspectEditableField(id:String):Pair<AccessibilityNodeInfo,AccessibilityNodeInfo>? {
        val owner=foregroundStudioRoots(allowImeFocus=true).singleOrNull() ?: return null
        val field=nodesIn(listOf(owner)).singleOrNull { it.viewIdResourceName?.substringAfterLast('/')==id }
            ?: return null
        val action=AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id
        return if(field.refresh() && field.isVisibleToUser && field.isEnabled &&
            field.isEditable && field.windowId==owner.windowId && field.packageName?.toString()==studioPackage &&
            field.viewIdResourceName?.substringAfterLast('/')==id && field.actionList.any { it.id==action })
            owner to field else null
    }

    private fun editableField(id:String):Pair<AccessibilityNodeInfo,AccessibilityNodeInfo> {
        val deadline=SystemClock.elapsedRealtime()+8_000L
        do {
            inspectEditableField(id)?.let { return it }
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        throw AssertionError("No editable field '$id' in the foreground Studio window")
    }

    /** Enter a synthetic name through Android's actual editable virtual node. */
    fun enterProjectName(value:String,windowId:Int?=null)=replaceEditableText(StudioActionId.PROJECT_NAME,value,windowId)

    fun replaceEditableText(id:String,value:String,windowId:Int?=null) {
        val (owner,field)=editableField(id)
        if(windowId!=null) assertEquals("Text input must stay in its original real window",windowId,owner.windowId)
        val action=AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id
        val arguments=android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
        }
        assertTrue("Field '$id' did not accept the real accessibility input",field.performAction(action,arguments))
        awaitVisibleLabel(id,value,windowId=owner.windowId,allowImeFocus=true)
    }

    private fun keyboardBounds():Rect? {
        val minHeight=kotlin.math.ceil(64*context.resources.displayMetrics.density).toInt()
        return ui.windows.asSequence().filter { it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .map { Rect().also(it::getBoundsInScreen) }
            .filter { it.height()>=minHeight && it.width()>0 }.maxByOrNull { it.width()*it.height() }
    }

    /** Ask Android for a real software IME, rather than simulating keyboard insets. */
    fun focusProjectNameWithKeyboard():Int {
        val name=StudioActionId.PROJECT_NAME
        val minimum=kotlin.math.ceil(48*context.resources.displayMetrics.density).toInt()
        fun nameTarget():CompactTapTarget? {
            val (owner,field)=inspectEditableField(name) ?: return null
            val bounds=Rect().also(field::getBoundsInScreen)
            val root=Rect().also(owner::getBoundsInScreen)
            val keyboard=keyboardBounds()
            if(!root.contains(bounds) || bounds.width()<minimum || bounds.height()<minimum ||
                keyboard!=null && Rect.intersects(keyboard,bounds)) return null
            return CompactTapTarget(owner.windowId,bounds,keyboard?.top)
        }
        // Same attestation as for other controls: a newly reopened dialog can
        // expose an editable node before its enter animation settles.
        val touchDeadline=SystemClock.elapsedRealtime()+8_000L
        var previous:CompactTapTarget?=null
        var touched:TouchReceipt?=null
        do {
            val current=nameTarget()
            if(current!=null && current==previous && current==nameTarget()) {
                touched=injectTouch(name,current)
                break
            }
            previous=current
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<touchDeadline)
        val owner=checkNotNull(touched) { "No stable, clear touch target for the Studio project name field" }.windowId
        val deadline=SystemClock.elapsedRealtime()+10_000L
        var foundKeyboard=false
        var fieldFocused=false
        do {
            val keyboard=keyboardBounds()
            val editable=inspectEditableField(name)
            val focused=editable?.let { (root,field) -> root.windowId==owner && field.isFocused }==true
            foundKeyboard=foundKeyboard || keyboard!=null
            fieldFocused=fieldFocused || focused
            if(keyboard!=null && focused) return owner
            SystemClock.sleep(100L)
        } while(SystemClock.elapsedRealtime()<deadline)
        throw AssertionError("The name field did not retain its Studio window with a real keyboard: " +
            "keyboardSeen=$foundKeyboard fieldFocused=$fieldFocused")
    }

    fun assertDisabledAboveKeyboard(id:Int,tag:String,windowId:Int) {
        val candidate=target(id,tag,imeRequired=true,expectEnabled=false)
        assertEquals("A disabled action must remain visible above the keyboard in the same form",windowId,candidate.windowId)
    }

    fun tapAboveKeyboard(id:Int,tag:String,windowId:Int):TouchReceipt {
        val candidate=target(id,tag,imeRequired=true)
        assertEquals("The keyboard action must remain in the same project dialog",windowId,candidate.windowId)
        return injectTouch(tag,candidate)
    }

    /** The real Cancel target must be in the fixed header, not the IME or scrollable form. */
    fun tapProjectHeaderCancelAboveKeyboard(windowId:Int):TouchReceipt {
        val tag=StudioActionId.CLOSE_PROJECTS
        val candidate=target(android.R.string.cancel,tag,imeRequired=true)
        val (owner,field)=editableField(StudioActionId.PROJECT_NAME)
        assertEquals(windowId,owner.windowId)
        assertEquals(windowId,candidate.windowId)
        val fieldBounds=Rect().also(field::getBoundsInScreen)
        assertTrue("The live Cancel target must be above the editable form",candidate.bounds.bottom<=fieldBounds.top)
        return injectTouch(tag,candidate)
    }

    fun tap(id:Int,tag:String):Long=tapInWindow(id,tag).atMs

    fun tapInWindow(id:Int,tag:String,windowId:Int?=null):TouchReceipt {
        val candidate=target(id,tag)
        if(windowId!=null) assertEquals("Export review must keep the original input window: $tag",windowId,candidate.windowId)
        return injectTouch(tag,candidate)
    }

    private fun injectTouch(tag:String,target:CompactTapTarget):TouchReceipt {
        val minimum=kotlin.math.ceil(48*context.resources.displayMetrics.density).toInt()
        assertTrue("Touch window lost foreground: $tag",
            foregroundStudioRoots(allowImeFocus=target.imeTop!=null).any { it.windowId==target.windowId })
        val keyboard=keyboardBounds()
        if(target.imeTop!=null) {
            checkNotNull(keyboard) { "The keyboard must still be visible at the actual touch" }
            assertTrue("Input would land in the keyboard: $tag",target.bounds.bottom<=keyboard.top)
        } else {
            assertTrue("Input would land in an overlapping keyboard: $tag",
                keyboard==null || !Rect.intersects(keyboard,target.bounds))
        }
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
        val ime=target.imeTop?.let { " controlBottomPx=${target.bounds.bottom} imeTopPx=$it" }.orEmpty()
        Log.i("AndroidMocksPickerProbe","compactTouch=$tag widthPx=${target.bounds.width()} heightPx=${target.bounds.height()} minimumPx=$minimum$ime")
        return TouchReceipt(observed,target.windowId)
    }

    private fun labelMatches(node:AccessibilityNodeInfo,label:String):Boolean =
        node.text?.toString()==label || node.contentDescription?.toString()==label

    private fun foregroundStudioRoots(allowImeFocus:Boolean=false):List<AccessibilityNodeInfo> {
        val active=ui.rootInActiveWindow
        if(active!=null) {
            if(active.packageName?.toString()==studioPackage) return listOf(active)
            // Some guests give the visible IME its own active accessibility
            // window although the project dialog keeps input focus under it.
            // Never accept an arbitrary other app or a background Studio window.
            if(!allowImeFocus || keyboardBounds()==null || ui.windows.none {
                    it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.id==active.windowId }) return emptyList()
            return ui.windows.filter { it.type==AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
                .mapNotNull { it.root }.filter { it.packageName?.toString()==studioPackage }
                .distinctBy { it.windowId }.takeIf { it.size==1 }.orEmpty()
        }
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
