package com.ifede.genie.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import android.accessibilityservice.GestureDescription
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.ifede.genie.core.ActionPolicy
import com.ifede.genie.core.ActionResult
import com.ifede.genie.core.ActionResultCode
import com.ifede.genie.core.GenieAction
import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.GenieScreenDescription
import com.ifede.genie.core.ObservedWindow
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenBounds
import com.ifede.genie.core.ScreenSnapshot
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class GenieAccessibilityService : AccessibilityService() {
    private val ids = AtomicLong(0L)
    private val screenshotExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val screenshotInFlight = AtomicBoolean(false)
    private val screenshotSequence = AtomicLong(0L)
    @Volatile private var latestFrameJpeg: ByteArray? = null
    @Volatile private var latestFrameAtMillis = 0L
    @Volatile private var latestFrameObservationId = -1L
    @Volatile private var lastGestureWasDispatched = false
    @Volatile private var lastGestureCompleted: Boolean? = null
    private val handler = Handler(Looper.getMainLooper())
    private var currentObservationId = 0L
    private var currentPackage: String? = null
    private var lastSnapshot: ScreenSnapshot? = null
    @Volatile private var latestAwarenessSnapshot: ScreenSnapshot? = null
    @Volatile private var latestAwarenessSummary: String = "INITIAL_SCREEN"
    @Volatile private var latestAwarenessDescription: String = "GSDL_VERSION: 1\nSTATE: WAITING_FOR_SCREEN"
    private val screenObservationRunnable = Runnable {
        if (!automationEnabled) return@Runnable
        runCatching {
            val previous = latestAwarenessSnapshot
            val fresh = observeForReasoning()
            val change = GenieScreenDescription.diff(previous, fresh)
            latestAwarenessSummary = change
            latestAwarenessSnapshot = fresh
            latestAwarenessDescription = GenieScreenDescription.describe(fresh.copy(changeSummary = change))
            requestScreenshot()
        }
    }
    private val targets = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var automationEnabled = true
    private var pendingConfirmation: GenieAction? = null
    private var pendingConfirmationAtMillis = 0L
    @Volatile var lastVerification: ActionResult? = null
        private set

    override fun onServiceConnected() {
        instance = this
        automationEnabled = true
        scheduleScreenObservation(0L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val changedEvent = event ?: return
        val eventPackage = changedEvent.packageName?.toString()
        // Ignore Genie overlay UI events so pressing Approve or Stop does not invalidate
        // the underlying app observation before the button handler runs.
        if (eventPackage == packageName) return
        val relevant = when (changedEvent.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_SELECTED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> true
            else -> false
        }
        if (!relevant) return
        // Any content/focus/window change invalidates old node IDs and pending approvals.
        invalidateObservation()
        // Coalesce bursts (such as list rebinding during scrolling) into one read.
        scheduleScreenObservation(SCREEN_OBSERVATION_DEBOUNCE_MS)
    }

    private fun scheduleScreenObservation(delayMs: Long) {
        handler.removeCallbacks(screenObservationRunnable)
        handler.postDelayed(screenObservationRunnable, delayMs)
    }

    fun latestScreenDescription(): String = latestAwarenessDescription

    /** Returns the newest locally captured visual frame when it is still fresh. */
    fun latestScreenJpeg(maxAgeMs: Long = 2_500L): ByteArray? {
        val observationId = currentObservationId
        if (observationId <= 0L || lastSnapshot?.observationId != observationId) return null
        if (latestFrameObservationId != observationId) return null
        if (latestFrameAtMillis <= 0L || System.currentTimeMillis() - latestFrameAtMillis > maxAgeMs) return null
        return latestFrameJpeg?.copyOf()
    }

    /** Requests a fresh frame from a worker thread, waiting briefly without blocking the UI thread. */
    fun captureFreshScreenJpeg(timeoutMs: Long = 900L): ByteArray? {
        latestScreenJpeg(500L)?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) return latestScreenJpeg(500L)
        val previousTimestamp = latestFrameAtMillis
        handler.post { requestScreenshot() }
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(100L, 2_000L)
        var lastRequestAt = 0L
        while (System.currentTimeMillis() < deadline) {
            val frame = latestScreenJpeg(500L)
            if (frame != null && latestFrameAtMillis > previousTimestamp) return frame
            val now = System.currentTimeMillis()
            if (now - lastRequestAt >= 150L) {
                handler.post { requestScreenshot() }
                lastRequestAt = now
            }
            try {
                Thread.sleep(25L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        return null
    }

    /**
     * Event-driven visual capture. The frame stays in memory and is only attached to a
     * Gemini request while a user-started reasoning/task session is active.
     */
    private fun requestScreenshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !automationEnabled) return
        val captureSnapshot = lastSnapshot
        if (captureSnapshot == null || currentObservationId != captureSnapshot.observationId ||
            !isScreenshotAllowed(captureSnapshot)) {
            latestFrameJpeg = null
            latestFrameAtMillis = 0L
            latestFrameObservationId = -1L
            screenshotSequence.incrementAndGet()
            screenshotInFlight.set(false)
            return
        }
        val captureObservationId = currentObservationId
        if (!screenshotInFlight.compareAndSet(false, true)) return
        val requestId = screenshotSequence.incrementAndGet()
        val captureStartedAt = System.currentTimeMillis()
        handler.postDelayed({
            if (screenshotSequence.get() == requestId) screenshotInFlight.set(false)
        }, SCREENSHOT_TIMEOUT_MS)
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hardware = screenshot.hardwareBuffer
                        var wrapped: Bitmap? = null
                        var bitmap: Bitmap? = null
                        var scaled: Bitmap? = null
                        try {
                            if (screenshotSequence.get() != requestId ||
                                System.currentTimeMillis() - captureStartedAt > MAX_SCREENSHOT_CALLBACK_AGE_MS ||
                                currentObservationId != captureObservationId ||
                                lastSnapshot?.observationId != captureObservationId) return
                            val currentSnapshot = lastSnapshot
                            if (currentSnapshot == null || !isScreenshotAllowed(currentSnapshot)) {
                                latestFrameJpeg = null
                                latestFrameAtMillis = 0L
                                latestFrameObservationId = -1L
                                return
                            }
                            wrapped = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                            bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            if (bitmap != null) {
                                val maxDimension = 1_280
                                val scale = minOf(1f, maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height))
                                val outputBitmap = if (scale < 1f) Bitmap.createScaledBitmap(
                                    bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                                    (bitmap.height * scale).toInt().coerceAtLeast(1), true
                                ) else bitmap
                                scaled = outputBitmap
                                val output = ByteArrayOutputStream()
                                outputBitmap.compress(Bitmap.CompressFormat.JPEG, 68, output)
                                val bytes = output.toByteArray()
                                if (bytes.isNotEmpty() && bytes.size <= MAX_SCREEN_FRAME_BYTES &&
                                    currentObservationId == captureObservationId &&
                                    lastSnapshot?.observationId == captureObservationId) {
                                    latestFrameJpeg = bytes
                                    latestFrameAtMillis = System.currentTimeMillis()
                                    latestFrameObservationId = captureObservationId
                                } else {
                                    latestFrameJpeg = null
                                    latestFrameAtMillis = 0L
                                    latestFrameObservationId = -1L
                                }
                            }
                        } catch (_: Exception) {
                            latestFrameJpeg = null
                            latestFrameAtMillis = 0L
                            latestFrameObservationId = -1L
                        } finally {
                            if (scaled != null && scaled !== bitmap) scaled.recycle()
                            bitmap?.recycle()
                            wrapped?.recycle()
                            runCatching { hardware.close() }
                            if (screenshotSequence.get() == requestId) screenshotInFlight.set(false)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (screenshotSequence.get() == requestId) {
                            latestFrameJpeg = null
                            latestFrameAtMillis = 0L
                            latestFrameObservationId = -1L
                            screenshotInFlight.set(false)
                        }
                    }
                }
            )
        } catch (_: Exception) {
            if (screenshotSequence.get() == requestId) screenshotInFlight.set(false)
        }
    }

    private fun isScreenshotAllowed(snapshot: ScreenSnapshot): Boolean =
        !containsSensitiveScreenContent(snapshot) &&
            snapshot.observedWindows.count { it.type == "APPLICATION" } <= 1 &&
            snapshot.observedWindows.none { it.type != "APPLICATION" } &&
            !hasBlockingNonApplicationWindow()

    private fun hasBlockingNonApplicationWindow(): Boolean {
        val screenArea = resources.displayMetrics.widthPixels.toLong() *
            resources.displayMetrics.heightPixels.toLong()
        if (screenArea <= 0L) return true
        return runCatching {
            windows.any { window ->
                when (window.type) {
                    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> true
                    AccessibilityWindowInfo.TYPE_SYSTEM -> {
                        val bounds = Rect()
                        window.getBoundsInScreen(bounds)
                        val area = bounds.width().toLong() * bounds.height().toLong()
                        val wideOverlay = bounds.width() >= resources.displayMetrics.widthPixels / 2 &&
                            bounds.height() >= resources.displayMetrics.heightPixels / 20
                        area >= screenArea / 20L || wideOverlay
                    }
                    else -> false
                }
            }
        }.getOrDefault(true)
    }

    private fun containsSensitiveScreenContent(snapshot: ScreenSnapshot): Boolean {
        val markers = listOf(
            "password", "passcode", "pin code", "one-time code", "one time code",
            "verification code", "authentication code", "security code", "otp",
            "cvv", "cvc", "card number", "account number", "routing number",
            "bank account", "wallet balance"
        )
        return snapshot.elements.any { element ->
            element.sensitive || markers.any { marker -> element.label.contains(marker, ignoreCase = true) }
        }
    }

    private fun mergeScreenChanges(previous: String, next: String): String = when {
        next == "NO_RELEVANT_ELEMENT_CHANGE" -> previous
        previous.isBlank() || previous == "NO_RELEVANT_ELEMENT_CHANGE" -> next
        previous.contains(next) -> previous
        else -> (previous + "; " + next).take(1200)
    }

    private fun invalidateObservation() {
        currentObservationId = -1L
        lastSnapshot = null
        pendingConfirmation = null
        pendingConfirmationAtMillis = 0L
        latestFrameJpeg = null
        latestFrameAtMillis = 0L
        latestFrameObservationId = -1L
        clearTargets()
    }

    override fun onInterrupt() { pendingConfirmation = null; pendingConfirmationAtMillis = 0L }

    override fun onDestroy() {
        stopAutomation()
        screenshotSequence.incrementAndGet()
        screenshotExecutor.shutdownNow()
        latestFrameJpeg = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun findTargetRoots(): List<Pair<AccessibilityWindowInfo, AccessibilityNodeInfo>> {
        val eligible = setOf(AccessibilityWindowInfo.TYPE_APPLICATION)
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
        pendingConfirmation = null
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
        val rawSnapshot = ScreenSnapshot(
            currentObservationId, primary, System.currentTimeMillis(), elements, observed,
            resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels
        )
        val observedChange = GenieScreenDescription.diff(latestAwarenessSnapshot, rawSnapshot)
        val changeSummary = mergeScreenChanges(latestAwarenessSummary, observedChange)
        latestAwarenessSnapshot = rawSnapshot
        latestAwarenessSummary = "NO_RELEVANT_ELEMENT_CHANGE"
        latestAwarenessDescription = GenieScreenDescription.describe(rawSnapshot.copy(changeSummary = changeSummary))
        val actionSnapshot = rawSnapshot.copy(changeSummary = changeSummary)
        lastSnapshot = actionSnapshot
        requestScreenshot()
        return actionSnapshot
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
        return ScreenSnapshot(
            observationId, primary, System.currentTimeMillis(), elements, observed,
            resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels
        )
    }

    private fun collect(
        node: AccessibilityNodeInfo, output: MutableList<ScreenElement>, depth: Int,
        sourcePackage: String?, sourceWindowId: String, idOffset: Int,
        registerTargets: Boolean = true, parentId: Int? = null
    ) {
        if (depth > 24 || output.size >= 250) return
        var childParentId = parentId
        val rawText = node.text?.toString().orEmpty()
        val rawDescription = node.contentDescription?.toString().orEmpty()
        val raw = if (rawText.isNotBlank()) rawText else rawDescription
        val label = when {
            node.isPassword -> "••••••"
            raw.isNotBlank() -> raw.take(180)
            node.isClickable -> findDescendantLabel(node, 0).take(180)
            else -> ""
        }
        if (label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable) {
            val id = idOffset + output.size + 1
            childParentId = id
            if (registerTargets) targets[id] = AccessibilityNodeInfo.obtain(node)
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            output += ScreenElement(
                id, when {
                    node.isEditable -> "input"
                    node.isCheckable -> "checkable"
                    node.isScrollable -> "scrollable"
                    node.isClickable -> "button"
                    else -> "text"
                }, label, node.isClickable, node.isEditable, node.isScrollable,
                sourcePackage, sourceWindowId,
                ScreenBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
                node.isVisibleToUser, node.isEnabled, node.isPassword, parentId
            )
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, output, depth + 1, sourcePackage, sourceWindowId, idOffset, registerTargets, childParentId)
            child.recycle()
        }
    }

    private fun sameObservedScreen(expected: ScreenSnapshot, actual: ScreenSnapshot): Boolean {
        if (expected.packageName != actual.packageName) return false
        fun signature(snapshot: ScreenSnapshot): List<List<Any?>> =
            snapshot.elements
                .filter { it.sourcePackage == snapshot.packageName }
                .sortedBy { it.id }
                .map { element ->
                    listOf(
                        element.id, element.role, element.label, element.bounds,
                        element.clickable, element.editable, element.scrollable,
                        element.visible, element.enabled, element.sensitive, element.parentId
                    )
                }
        return signature(expected) == signature(actual)
    }

    private fun findDescendantLabel(node: AccessibilityNodeInfo, depth: Int): String {
        if (depth >= 5) return ""
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val value = try {
                if (child.isPassword || !child.isVisibleToUser || child.isClickable) "" else {
                    child.text?.toString()?.takeIf { it.isNotBlank() }
                        ?: child.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                        ?: findDescendantLabel(child, depth + 1)
                }
            } finally {
                child.recycle()
            }
            if (value.isNotBlank()) return value
        }
        return ""
    }

    private fun actionTargetLabel(node: AccessibilityNodeInfo?): String {
        if (node == null || node.isPassword) return ""
        return node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ?: findDescendantLabel(node, 0)
    }

    fun execute(action: GenieAction): ActionResult = executeInternal(action, false)

    /** Callback fires only after post-action verification, or immediately for a rejected/paused action. */
    fun execute(action: GenieAction, completion: (ActionResult) -> Unit): ActionResult {
        val result = executeInternal(action, false, completion)
        if (result.code != ActionResultCode.EXECUTED_PENDING_VERIFICATION) completion(result)
        return result
    }

    private fun executeInternal(
        action: GenieAction,
        approved: Boolean,
        onVerified: ((ActionResult) -> Unit)? = null
    ): ActionResult {
        if (!automationEnabled) return ActionResult(ActionResultCode.STOPPED, "Genie automation is stopped.")
        if (!approved && pendingConfirmation != null) {
            pendingConfirmation = null
            pendingConfirmationAtMillis = 0L
        }
        ActionPolicy.validate(action)?.let { return it }
        if (action.observationId != currentObservationId || lastSnapshot?.observationId != action.observationId)
            return ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed. Observe it again before acting.")
        if (action.expectedPackage != null && action.expectedPackage != currentPackage)
            return ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed.")
        val node = action.targetId?.let { targets[it] }
        if (action.type !in setOf(GenieActionType.GLOBAL_BACK, GenieActionType.GLOBAL_HOME, GenieActionType.SWIPE, GenieActionType.TAP_AT) && node == null)
            return ActionResult(ActionResultCode.REJECTED_TARGET, "That target is no longer available.")
        if (node != null && (!node.isVisibleToUser || !node.isEnabled))
            return ActionResult(ActionResultCode.REJECTED_TARGET, "The selected control is hidden or disabled.")
        if (action.type == GenieActionType.TYPE_TEXT && node?.isPassword == true)
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Genie will not enter text into password fields.")
        val label = actionTargetLabel(node)
        if (ActionPolicy.requiresConfirmation(action, label) && !approved) {
            pendingConfirmation = action
            pendingConfirmationAtMillis = System.currentTimeMillis()
            return ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "This action needs your approval in the floating controls.")
        }
        val before = lastSnapshot
        if (!perform(action, node)) return ActionResult(ActionResultCode.EXECUTION_FAILED, "Android did not accept the action.")
        pendingConfirmation = null
        pendingConfirmationAtMillis = 0L
        lastVerification = ActionResult(ActionResultCode.EXECUTED_PENDING_VERIFICATION,
            "Action started. Genie is checking the screen; it will not automatically retry.")
        val gestureDuration = when (action.type) {
            GenieActionType.SWIPE -> action.swipeDurationMs?.toLong() ?: 0L
            GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD -> SCROLL_DURATION_MS
            GenieActionType.CLICK, GenieActionType.TAP_AT -> TAP_DURATION_MS
            else -> 0L
        }
        handler.postDelayed({ verifyAfterAction(action, before, onVerified) },
            maxOf(VERIFICATION_DELAY_MS, gestureDuration + GESTURE_SETTLE_MS))
        return lastVerification!!
    }

    private fun perform(action: GenieAction, node: AccessibilityNodeInfo?): Boolean = when (action.type) {
        GenieActionType.GLOBAL_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        GenieActionType.GLOBAL_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        // Prefer a real touch at the current on-screen bounds; accessibility click is a fallback
        // for controls that do not accept injected gestures.
        GenieActionType.CLICK -> node?.let { it.isEnabled && it.isVisibleToUser && (dispatchTap(it) || it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) } ?: false
        GenieActionType.TAP_AT -> dispatchNormalizedTap(action.tapX!!, action.tapY!!)
        GenieActionType.TYPE_TEXT -> {
            if (node?.isEditable != true || !node.isEnabled || !node.isVisibleToUser) false else {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
        }
        GenieActionType.SCROLL_FORWARD -> node?.let {
            it.isScrollable && it.isVisibleToUser && (dispatchScroll(it, forward = true) ||
                it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
        } ?: false
        GenieActionType.SCROLL_BACKWARD -> node?.let {
            it.isScrollable && it.isVisibleToUser && (dispatchScroll(it, forward = false) ||
                it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))
        } ?: false
        GenieActionType.SWIPE -> {
            val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val height = resources.displayMetrics.heightPixels.coerceAtLeast(1)
            val max = GenieAction.SWIPE_COORDINATE_MAX.toFloat()
            val startX = action.swipeStartX!! / max * (width - 1)
            val startY = action.swipeStartY!! / max * (height - 1)
            val endX = action.swipeEndX!! / max * (width - 1)
            val endY = action.swipeEndY!! / max * (height - 1)
            dispatchPathGesture(startX, startY, endX, endY, action.swipeDurationMs!!.toLong())
        }
    }

    private fun dispatchNormalizedTap(x: Int, y: Int): Boolean {
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val height = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val max = GenieAction.SWIPE_COORDINATE_MAX.toFloat()
        val px = x / max * (width - 1)
        val py = y / max * (height - 1)
        return dispatchPathGesture(px, py, px + 1f, py + 1f, TAP_DURATION_MS)
    }

    private fun dispatchTap(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val height = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        if (!bounds.intersect(0, 0, width, height) ||
            bounds.width() <= 0 || bounds.height() <= 0) return false
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        return dispatchPathGesture(x, y, x + 1f, y + 1f, TAP_DURATION_MS)
    }

    private fun dispatchScroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val height = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        if (!bounds.intersect(0, 0, width, height) ||
            bounds.width() < MIN_GESTURE_REGION_PX || bounds.height() < MIN_GESTURE_REGION_PX) return false
        val x = bounds.exactCenterX()
        val inset = (bounds.height() * 0.22f).coerceAtMost(bounds.height() / 3f)
        val top = bounds.top + inset
        val bottom = bounds.bottom - inset
        val startY = if (forward) bottom else top
        val endY = if (forward) top else bottom
        return dispatchPathGesture(x, startY, x, endY, SCROLL_DURATION_MS)
    }

    private fun dispatchPathGesture(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(1L, 10_000L))
        lastGestureCompleted = null
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    lastGestureCompleted = true
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    lastGestureCompleted = false
                }
            },
            handler
        )
        lastGestureWasDispatched = accepted
        if (!accepted) lastGestureCompleted = false
        return accepted
    }

    private fun verifyAfterAction(
        action: GenieAction,
        before: ScreenSnapshot?,
        onVerified: ((ActionResult) -> Unit)? = null
    ) {
        if (!automationEnabled) {
            lastGestureWasDispatched = false
            lastGestureCompleted = null
            onVerified?.invoke(ActionResult(ActionResultCode.STOPPED, "Genie automation is stopped."))
            return
        }
        if (lastGestureWasDispatched && lastGestureCompleted != true) {
            val result = ActionResult(
                ActionResultCode.VERIFICATION_UNCERTAIN,
                if (lastGestureCompleted == false) "Android cancelled the touch gesture. No retry was made."
                else "Android did not confirm completion of the touch gesture. No retry was made."
            )
            lastVerification = result
            lastGestureWasDispatched = false
            lastGestureCompleted = null
            onVerified?.invoke(result)
            return
        }
        val after = observeScreen()
        val changed = before != null && (before.packageName != after.packageName ||
            before.elements.map { listOf(it.role, it.label, it.bounds, it.clickable, it.editable, it.scrollable, it.visible, it.enabled, it.sensitive, it.parentId) } !=
            after.elements.map { listOf(it.role, it.label, it.bounds, it.clickable, it.editable, it.scrollable, it.visible, it.enabled, it.sensitive, it.parentId) })
        val verified = when (action.type) {
            GenieActionType.TYPE_TEXT -> {
                val targetBefore = before?.elements?.firstOrNull { it.id == action.targetId }
                val targetAfter = after.elements.filter { element ->
                    element.editable && element.sourcePackage == before?.packageName &&
                        (element.id == action.targetId || (targetBefore?.bounds != null && element.bounds == targetBefore.bounds))
                }
                !action.text.isNullOrBlank() && targetAfter.any {
                    it.label == action.text || it.label.contains(action.text)
                }
            }
            GenieActionType.GLOBAL_BACK, GenieActionType.GLOBAL_HOME -> changed
            // A completed gesture is not proof that it hit the intended control.
            // Require an observable UI change before advancing a task.
            GenieActionType.CLICK, GenieActionType.TAP_AT,
            GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD,
            GenieActionType.SWIPE -> changed && (!lastGestureWasDispatched || lastGestureCompleted == true)
        }
        lastGestureWasDispatched = false
        lastGestureCompleted = null
        val result = if (verified)
            ActionResult(ActionResultCode.VERIFIED, "The action result was verified.")
        else ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "The action was accepted, but its result could not be confirmed. No retry was made.")
        lastVerification = result
        onVerified?.invoke(result)
        Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
    }

    fun cancelPendingAction() {
        pendingConfirmation = null
        pendingConfirmationAtMillis = 0L
    }

    fun pendingActionSummary(): String {
        val action = pendingConfirmation ?: return "No action is waiting for approval."
        val label = action.targetId?.let { targets[it] }?.let(::actionTargetLabel).orEmpty()
        return "App: ${currentPackage ?: "unknown"}\nAction: ${action.type.name}\nTarget: ${label.ifBlank { "Unlabelled control" }}"
    }

    fun approvePendingAction(): ActionResult = approvePendingAction(null)

    fun approvePendingAction(completion: ((ActionResult) -> Unit)?): ActionResult {
        val action = pendingConfirmation
        if (action == null) {
            val result = ActionResult(ActionResultCode.REJECTED_INPUT, "There is no action waiting for approval.")
            completion?.invoke(result)
            return result
        }
        if (System.currentTimeMillis() - pendingConfirmationAtMillis > APPROVAL_TTL_MS) {
            pendingConfirmation = null
            pendingConfirmationAtMillis = 0L
            val result = ActionResult(ActionResultCode.REJECTED_TARGET, "This approval expired because too much time passed. Observe the screen and request the action again.")
            completion?.invoke(result)
            return result
        }
        val baseline = lastSnapshot
        val fresh = observeForReasoning()
        if (baseline == null || !sameObservedScreen(baseline, fresh)) {
            pendingConfirmation = null
            pendingConfirmationAtMillis = 0L
            val result = ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed while approval was pending. Observe it and request the action again.")
            completion?.invoke(result)
            return result
        }
        pendingConfirmation = null
        pendingConfirmationAtMillis = 0L
        val result = executeInternal(action, true, completion)
        if (completion != null && result.code != ActionResultCode.EXECUTED_PENDING_VERIFICATION) completion(result)
        return result
    }

    fun stopAutomation() {
        automationEnabled = false
        pendingConfirmation = null
        pendingConfirmationAtMillis = 0L
        latestFrameJpeg = null
        latestFrameAtMillis = 0L
        latestFrameObservationId = -1L
        lastGestureWasDispatched = false
        lastGestureCompleted = null
        screenshotSequence.incrementAndGet()
        screenshotInFlight.set(false)
        handler.removeCallbacks(screenObservationRunnable)
        clearTargets()
    }
    fun resumeAutomation() { automationEnabled = true; scheduleScreenObservation(0L) }
    private fun clearTargets() {
        targets.values.forEach { runCatching { it.recycle() } }
        targets.clear()
    }

    companion object {
        private const val VERIFICATION_DELAY_MS = 650L
        private const val GESTURE_SETTLE_MS = 350L
        private const val APPROVAL_TTL_MS = 30_000L
        private const val SCREEN_OBSERVATION_DEBOUNCE_MS = 90L
        private const val TAP_DURATION_MS = 90L
        private const val SCROLL_DURATION_MS = 380L
        private const val MIN_GESTURE_REGION_PX = 24
        private const val MAX_SCREEN_FRAME_BYTES = 900_000
        private const val SCREENSHOT_TIMEOUT_MS = 3_000L
        private const val MAX_SCREENSHOT_CALLBACK_AGE_MS = 1_200L
        @Volatile private var instance: GenieAccessibilityService? = null
        fun current(): GenieAccessibilityService? = instance
        fun approveFromOverlay(): ActionResult = instance?.approvePendingAction()
            ?: ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
        fun approveFromOverlay(completion: (ActionResult) -> Unit): ActionResult {
            val service = instance
            if (service == null) {
                val result = ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
                completion(result)
                return result
            }
            return service.approvePendingAction(completion)
        }
        fun pendingSummary(): String = instance?.pendingActionSummary()
            ?: "Genie screen observation is unavailable."
        fun cancelPendingFromOverlay() { instance?.cancelPendingAction() }
        fun stopFromOverlay() { instance?.stopAutomation() }
    }
}
