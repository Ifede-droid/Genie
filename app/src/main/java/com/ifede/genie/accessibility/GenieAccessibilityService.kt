package com.ifede.genie.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.ifede.genie.core.ActionPolicy
import com.ifede.genie.core.ActionResult
import com.ifede.genie.core.ActionResultCode
import com.ifede.genie.core.GenieAction
import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.ObservedWindow
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenBounds
import com.ifede.genie.core.ScreenSnapshot
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GenieAccessibilityService : AccessibilityService() {
    private val ids = AtomicLong(0L)
    private val handler = Handler(Looper.getMainLooper())
    private var currentObservationId = 0L
    private var currentPackage: String? = null
    private var lastSnapshot: ScreenSnapshot? = null
    private val targets = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var automationEnabled = true
    private var lastActionFingerprint: String? = null
    private var lastActionScreenSignature: String? = null
    private var repeatedActionCount = 0
    private var lastActionAtMillis = 0L
    private data class PendingConfirmation(
        val action: GenieAction,
        val packageName: String?,
        val role: String,
        val label: String,
        val text: String?,
        val createdAt: Long = System.currentTimeMillis()
    )
    private var pendingConfirmation: PendingConfirmation? = null
    @Volatile var lastVerification: ActionResult? = null
        private set
    @Volatile private var verificationLatch: CountDownLatch? = null

    override fun onServiceConnected() { instance = this; automationEnabled = true }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val eventPackage = event?.packageName?.toString() ?: return
        // Keep a pending approval intact while unrelated windows/apps generate events.
        // Approval performs a fresh observation and validates the original app/target.
        if (pendingConfirmation != null) return
        if (eventPackage != packageName && currentPackage != null && eventPackage != currentPackage) {
            invalidateObservation()
        }
    }

    private fun invalidateObservation() {
        currentObservationId = -1L
        lastSnapshot = null
        pendingConfirmation = null
        clearTargets()
    }

    override fun onInterrupt() { cancelPendingConfirmation() }

    override fun onDestroy() {
        stopAutomation()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun findTargetRoots(): List<Pair<AccessibilityWindowInfo, AccessibilityNodeInfo>> {
        val eligible = setOf(
            AccessibilityWindowInfo.TYPE_APPLICATION,
            AccessibilityWindowInfo.TYPE_INPUT_METHOD,
            AccessibilityWindowInfo.TYPE_SYSTEM
        )
        return windows.asSequence().filter { it.type in eligible }
            .sortedByDescending { it.layer }
            .mapNotNull { window ->
                val root = window.root ?: return@mapNotNull null
                if (root.packageName?.toString() == packageName) {
                    root.recycle()
                    null
                } else window to root
            }.toList()
    }

    private fun windowTypeName(type: Int): String = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "APPLICATION"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "KEYBOARD"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "SYSTEM"
        else -> "OTHER"
    }

    fun observeScreen(): ScreenSnapshot {
        clearTargets()
        val roots = findTargetRoots()
        val primary = roots.firstOrNull {
            it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.first.isFocused
        }?.second?.packageName?.toString()
            ?: roots.firstOrNull { it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.second?.packageName?.toString()
        currentPackage = primary
        currentObservationId = ids.incrementAndGet()
        val elements = mutableListOf<ScreenElement>()
        val observed = mutableListOf<ObservedWindow>()

        roots.forEachIndexed { index, (window, root) ->
            val source = root.packageName?.toString()
            val windowId = "window-${window.id}-${index}"
            val windowElements = mutableListOf<ScreenElement>()
            collect(root, windowElements, 0, source, windowId, elements.size)
            elements += windowElements
            observed += ObservedWindow(windowId, windowTypeName(window.type), source, windowElements.size)
            root.recycle()
        }
        val metrics = resources.displayMetrics
        return ScreenSnapshot(currentObservationId, primary, System.currentTimeMillis(), elements, observed,
            metrics.widthPixels, metrics.heightPixels).also { lastSnapshot = it }
    }

    /** Read-only observation for AI context; it must not clear pending approvals or replace action targets. */
    fun observeForReasoning(): ScreenSnapshot {
        val roots = findTargetRoots()
        val primary = roots.firstOrNull {
            it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.first.isFocused
        }?.second?.packageName?.toString()
            ?: roots.firstOrNull { it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.second?.packageName?.toString()
        val observationId = ids.incrementAndGet()
        val elements = mutableListOf<ScreenElement>()
        val observed = mutableListOf<ObservedWindow>()
        roots.forEachIndexed { index, (window, root) ->
            val source = root.packageName?.toString()
            val windowId = "reasoning-window-${window.id}-${index}"
            val windowElements = mutableListOf<ScreenElement>()
            collect(root, windowElements, 0, source, windowId, elements.size, registerTargets = false)
            elements += windowElements
            observed += ObservedWindow(windowId, windowTypeName(window.type), source, windowElements.size)
            root.recycle()
        }
        val metrics = resources.displayMetrics
        return ScreenSnapshot(observationId, primary, System.currentTimeMillis(), elements, observed,
            metrics.widthPixels, metrics.heightPixels)
    }

    private fun collect(
        node: AccessibilityNodeInfo, output: MutableList<ScreenElement>, depth: Int,
        sourcePackage: String?, sourceWindowId: String, idOffset: Int, registerTargets: Boolean = true
    ) {
        if (depth > 24 || output.size >= 250) return
        val rawText = node.text?.toString().orEmpty()
        val rawDescription = node.contentDescription?.toString().orEmpty()
        val raw = if (rawText.isNotBlank()) rawText else rawDescription
        val label = when {
            node.isPassword -> "••••••"
            raw.isNotBlank() -> raw.take(180)
            node.isClickable -> descendantLabel(node, 180)
            else -> ""
        }
        if (label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable) {
            val id = idOffset + output.size + 1
            if (registerTargets) targets[id] = AccessibilityNodeInfo.obtain(node)
            output += ScreenElement(
                id, when {
                    node.isEditable -> "input"
                    node.isCheckable -> "checkable"
                    node.isScrollable -> "scrollable"
                    node.isClickable -> "button"
                    else -> "text"
                }, label, node.isClickable, node.isEditable, node.isScrollable,
                sourcePackage, sourceWindowId,
                Rect().also { node.getBoundsInScreen(it) }.let { ScreenBounds(it.left, it.top, it.right, it.bottom) }
            )
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, output, depth + 1, sourcePackage, sourceWindowId, idOffset, registerTargets)
            child.recycle()
        }
    }

    /** Text from non-clickable, non-password descendants gives compound clickable rows a usable name. */
    private fun descendantLabel(parent: AccessibilityNodeInfo, maxLength: Int): String {
        val parts = mutableListOf<String>()
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 8 || parts.sumOf { it.length } >= maxLength || node.isPassword) return
            val own = node.text?.toString()?.trim().orEmpty()
                .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }
            if (!node.isClickable && own.isNotBlank() && own != "••••••") {
                parts += own
            } else {
                for (index in 0 until node.childCount) {
                    val child = node.getChild(index) ?: continue
                    visit(child, depth + 1)
                    child.recycle()
                    if (parts.sumOf { it.length } >= maxLength) break
                }
            }
        }
        for (index in 0 until parent.childCount) {
            val child = parent.getChild(index) ?: continue
            visit(child, 1)
            child.recycle()
            if (parts.sumOf { it.length } >= maxLength) break
        }
        return parts.joinToString(" • ").take(maxLength)
    }

    private fun nodeLabel(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        if (node.isPassword) return "••••••"
        val own = node.text?.toString()?.takeIf(String::isNotBlank)
            ?: node.contentDescription?.toString()?.takeIf(String::isNotBlank)
        return (own ?: if (node.isClickable) descendantLabel(node, 180) else "").orEmpty().take(180)
    }

    private fun roleFor(node: AccessibilityNodeInfo): String = when {
        node.isEditable -> "input"
        node.isCheckable -> "checkable"
        node.isScrollable -> "scrollable"
        node.isClickable -> "button"
        else -> "text"
    }

    fun execute(action: GenieAction): ActionResult = executeInternal(action, false)

    private fun executeInternal(action: GenieAction, approved: Boolean): ActionResult {
        if (!automationEnabled) return ActionResult(ActionResultCode.STOPPED, "Genie automation is stopped.")
        ActionPolicy.validate(action)?.let { return it }
        if (action.observationId != currentObservationId || lastSnapshot?.observationId != action.observationId)
            return ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed. Observe it again before acting.")
        if (action.expectedPackage != null && action.expectedPackage != currentPackage)
            return ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed.")
        val node = action.targetId?.let { targets[it] }
        if (action.type !in setOf(GenieActionType.GLOBAL_BACK, GenieActionType.TAP_AT, GenieActionType.SWIPE,
                GenieActionType.LONG_PRESS, GenieActionType.DRAG, GenieActionType.LAUNCH_APP) && node == null)
            return ActionResult(ActionResultCode.REJECTED_TARGET, "That target is no longer available.")
        if (action.type == GenieActionType.TYPE_TEXT && node?.isPassword == true)
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Genie will not enter text into password fields.")
        val coordinateTarget = if (action.type in setOf(
                GenieActionType.TAP_AT, GenieActionType.LONG_PRESS, GenieActionType.SWIPE, GenieActionType.DRAG
            )) {
            val pointX = action.x
            val pointY = action.y
            if (pointX != null && pointY != null && lastSnapshot != null)
                com.ifede.genie.core.GslScreenLanguage.nearestObject(lastSnapshot!!, pointX, pointY)
            else null
        } else null
        val label = nodeLabel(node).ifBlank { coordinateTarget?.label.orEmpty() }
        val currentScreenSignature = lastSnapshot?.let { snapshot ->
            snapshot.packageName.orEmpty() + "|" + snapshot.elements.joinToString("|") { "${it.role}:${it.label}" }
        }.orEmpty()
        val fingerprint = listOf(
            action.type.name, action.targetId?.toString().orEmpty(), action.text.orEmpty(),
            action.x?.let { "%.3f".format(java.util.Locale.US, it) }.orEmpty(),
            action.y?.let { "%.3f".format(java.util.Locale.US, it) }.orEmpty(),
            action.endX?.let { "%.3f".format(java.util.Locale.US, it) }.orEmpty(),
            action.endY?.let { "%.3f".format(java.util.Locale.US, it) }.orEmpty(),
            action.appName.orEmpty()
        ).joinToString(":")
        val now = System.currentTimeMillis()
        if (fingerprint == lastActionFingerprint && currentScreenSignature == lastActionScreenSignature &&
            now - lastActionAtMillis <= DUPLICATE_ACTION_WINDOW_MS) {
            repeatedActionCount++
        } else {
            repeatedActionCount = 1
        }
        if (repeatedActionCount > MAX_IDENTICAL_ACTIONS_WITHOUT_SCREEN_CHANGE) {
            return ActionResult(ActionResultCode.REJECTED_INPUT,
                "Genie stopped a repeated action because the screen has not changed. It will observe again instead of looping.")
        }
        lastActionFingerprint = fingerprint
        lastActionScreenSignature = currentScreenSignature
        lastActionAtMillis = now
        if (ActionPolicy.requiresConfirmation(action, label) && !approved) {
            pendingConfirmation = PendingConfirmation(
                action = action,
                packageName = currentPackage,
                role = node?.let(::roleFor) ?: coordinateTarget?.role.orEmpty(),
                label = label,
                text = action.text
            )
            return ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "This action needs your on-screen approval.")
        }
        val before = lastSnapshot
        if (!perform(action, node)) return ActionResult(ActionResultCode.EXECUTION_FAILED, "Android did not accept the action.")
        pendingConfirmation = null
        lastVerification = ActionResult(ActionResultCode.EXECUTED_PENDING_VERIFICATION,
            "Action started. Genie is checking the screen; it will not automatically retry.")
        verificationLatch = CountDownLatch(1)
        val verificationDelay = when (action.type) {
            GenieActionType.TAP_AT -> 350L
            GenieActionType.LONG_PRESS, GenieActionType.SWIPE, GenieActionType.DRAG ->
                (action.durationMs ?: 700L) + 350L
            GenieActionType.LAUNCH_APP -> 1200L
            else -> VERIFICATION_DELAY_MS
        }
        handler.postDelayed({ verifyAfterAction(action, before) }, verificationDelay)
        return lastVerification!!
    }

    private fun perform(action: GenieAction, node: AccessibilityNodeInfo?): Boolean = when (action.type) {
        GenieActionType.GLOBAL_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        GenieActionType.CLICK -> node?.isEnabled == true && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        GenieActionType.TYPE_TEXT -> {
            if (node?.isEditable != true || !node.isEnabled) false else {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
        }
        GenieActionType.SCROLL_FORWARD -> node?.isScrollable == true &&
            (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) || swipeWithin(node, true))
        GenieActionType.SCROLL_BACKWARD -> node?.isScrollable == true &&
            (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) || swipeWithin(node, false))
        GenieActionType.TAP_AT -> dispatchNormalizedGesture(action.x!!, action.y!!, action.x!!, action.y!!, 90L)
        GenieActionType.LONG_PRESS -> dispatchNormalizedGesture(action.x!!, action.y!!, action.x!!, action.y!!, action.durationMs ?: 900L)
        GenieActionType.SWIPE -> dispatchNormalizedGesture(action.x!!, action.y!!, action.endX!!, action.endY!!, action.durationMs ?: 350L)
        GenieActionType.DRAG -> dispatchNormalizedGesture(action.x!!, action.y!!, action.endX!!, action.endY!!, action.durationMs ?: 700L)
        GenieActionType.LAUNCH_APP -> launchInstalledApp(action.appName!!)
    }

    private fun dispatchNormalizedGesture(x: Float, y: Float, endX: Float, endY: Float, duration: Long): Boolean {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) return false
        val startX = x * width
        val startY = y * height
        val finishX = endX * width
        val finishY = endY * height
        val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val navId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val statusBar = if (statusId > 0) resources.getDimensionPixelSize(statusId) else 0
        val navBar = if (navId > 0) resources.getDimensionPixelSize(navId) else 0
        if (startX !in 1f..(width - 1).toFloat() || finishX !in 1f..(width - 1).toFloat() ||
            startY < statusBar || finishY < statusBar || startY > height - navBar || finishY > height - navBar) return false
        val path = Path().apply { moveTo(startX, startY); lineTo(finishX, finishY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration.coerceIn(80L, 5000L))).build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = Unit
            override fun onCancelled(gestureDescription: GestureDescription?) {
                lastVerification = ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "Android cancelled the gesture. Genie did not retry it.")
                verificationLatch?.countDown()
            }
        }, handler)
    }

    private fun launchInstalledApp(requestedName: String): Boolean {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(launcher, 0).filter {
            it.loadLabel(packageManager).toString().equals(requestedName.trim(), ignoreCase = true)
        }
        if (matches.size != 1) return false
        val launch = packageManager.getLaunchIntentForPackage(matches.single().activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { startActivity(launch); true }.getOrDefault(false)
    }

    /**
     * Fallback for scroll containers that expose a scrollable node but do not implement
     * ACTION_SCROLL_FORWARD/BACKWARD. Forward scrolls content toward later items (finger up).
     */
    private fun swipeWithin(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val metrics = resources.displayMetrics
        if (!bounds.intersect(0, 0, metrics.widthPixels, metrics.heightPixels)) return false
        if (bounds.height() < 200 || bounds.width() < 80) return false
        val x = bounds.exactCenterX()
        val startY = if (forward) bounds.top + bounds.height() * 0.78f
            else bounds.top + bounds.height() * 0.22f
        val endY = if (forward) bounds.top + bounds.height() * 0.22f
            else bounds.top + bounds.height() * 0.78f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 350L))
            .build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                // The normal post-action screen verification remains authoritative.
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                lastVerification = ActionResult(
                    ActionResultCode.VERIFICATION_UNCERTAIN,
                    "Android cancelled the scroll gesture. Genie did not retry it."
                )
                verificationLatch?.countDown()
            }
        }, handler)
    }

    private fun verifyAfterAction(action: GenieAction, before: ScreenSnapshot?) {
        if (!automationEnabled) return
        val after = observeScreen()
        val changed = before != null && (before.packageName != after.packageName ||
            before.elements.map { it.role to it.label } != after.elements.map { it.role to it.label })
        val verified = when (action.type) {
            GenieActionType.TYPE_TEXT -> after.elements.any { it.label == action.text || it.label.contains(action.text.orEmpty()) }
            GenieActionType.LAUNCH_APP -> after.packageName != before?.packageName
            GenieActionType.TAP_AT, GenieActionType.SWIPE, GenieActionType.LONG_PRESS, GenieActionType.DRAG -> changed
            else -> changed
        }
        lastVerification = if (verified)
            ActionResult(ActionResultCode.VERIFIED, "The screen changed as expected.")
        else ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "The action was accepted, but its result could not be confirmed. No retry was made.")
        verificationLatch?.countDown()
        Toast.makeText(this, lastVerification?.message, Toast.LENGTH_SHORT).show()
    }

    fun awaitLastVerification(timeoutMs: Long): ActionResult {
        val latch = verificationLatch
            ?: return lastVerification ?: ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "No verification result is available.")
        val completed = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        return if (completed) lastVerification
            ?: ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "No verification result is available.")
        else ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "The action was accepted, but verification timed out. No retry was made.")
    }

    fun pendingActionSummary(): String {
        val pending = pendingConfirmation ?: return "No action is waiting for approval."
        if (System.currentTimeMillis() - pending.createdAt > APPROVAL_TIMEOUT_MS) {
            pendingConfirmation = null
            return "Approval expired. Genie did not act."
        }
        return buildString {
            append("App: ").append(pending.packageName ?: "unknown")
            append("\nAction: ").append(pending.action.type.name.replace('_', ' '))
            append("\nTarget: ").append(pending.label.ifBlank { "Unlabelled control" })
            if (!pending.text.isNullOrBlank()) append("\nText to enter: ").append(pending.text)
            append("\nExpires in: ").append(((APPROVAL_TIMEOUT_MS - (System.currentTimeMillis() - pending.createdAt)) / 1000L).coerceAtLeast(0)).append("s")
        }
    }

    fun cancelPendingConfirmation() {
        pendingConfirmation = null
    }

    fun approvePendingAction(): ActionResult {
        val pending = pendingConfirmation
            ?: return ActionResult(ActionResultCode.REJECTED_INPUT, "There is no action waiting for approval.")
        if (System.currentTimeMillis() - pending.createdAt > APPROVAL_TIMEOUT_MS) {
            pendingConfirmation = null
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Approval expired. Genie did not act.")
        }
        val fresh = observeScreen()
        if (fresh.packageName != pending.packageName) {
            pendingConfirmation = null
            return ActionResult(ActionResultCode.REJECTED_PACKAGE, "The original app is no longer active. Genie did not act.")
        }
        val coordinateAction = pending.action.type in setOf(GenieActionType.TAP_AT, GenieActionType.SWIPE,
            GenieActionType.LONG_PRESS, GenieActionType.DRAG)
        val updated = if (pending.action.type == GenieActionType.GLOBAL_BACK || coordinateAction ||
            pending.action.type == GenieActionType.LAUNCH_APP) {
            pending.action.copy(observationId = fresh.observationId, expectedPackage = fresh.packageName)
        } else {
            val matches = fresh.elements.filter { element ->
                element.sourcePackage == pending.packageName &&
                    element.role == pending.role && element.label == pending.label &&
                    when (pending.action.type) {
                        GenieActionType.CLICK -> element.clickable
                        GenieActionType.TYPE_TEXT -> element.editable
                        GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD -> element.scrollable
                        GenieActionType.GLOBAL_BACK, GenieActionType.TAP_AT, GenieActionType.SWIPE,
                        GenieActionType.LONG_PRESS, GenieActionType.DRAG, GenieActionType.LAUNCH_APP -> false
                    }
            }
            if (matches.size != 1) {
                pendingConfirmation = null
                return ActionResult(ActionResultCode.REJECTED_TARGET,
                    "The approved target is no longer unique. Genie did not act.")
            }
            pending.action.copy(
                targetId = matches.single().id,
                observationId = fresh.observationId,
                expectedPackage = fresh.packageName
            )
        }
        pendingConfirmation = null
        return executeInternal(updated, true)
    }

    fun stopAutomation() {
        automationEnabled = false
        cancelPendingConfirmation()
        handler.removeCallbacksAndMessages(null)
        verificationLatch?.countDown()
        verificationLatch = null
        clearTargets()
    }
    fun resumeAutomation() { automationEnabled = true }
    private fun clearTargets() {
        targets.values.forEach { runCatching { it.recycle() } }
        targets.clear()
    }

    companion object {
        private const val VERIFICATION_DELAY_MS = 650L
        private const val APPROVAL_TIMEOUT_MS = 30_000L
        private const val DUPLICATE_ACTION_WINDOW_MS = 12_000L
        private const val MAX_IDENTICAL_ACTIONS_WITHOUT_SCREEN_CHANGE = 2
        @Volatile private var instance: GenieAccessibilityService? = null
        fun current(): GenieAccessibilityService? = instance
        fun approveFromOverlay(): ActionResult = instance?.approvePendingAction()
            ?: ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
        fun pendingSummary(): String = instance?.pendingActionSummary()
            ?: "Genie screen observation is unavailable."
        fun stopFromOverlay() { instance?.stopAutomation() }
    }
}
