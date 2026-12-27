package com.ifede.genie.accessibility

import android.accessibilityservice.AccessibilityService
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
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenSnapshot
import java.util.concurrent.atomic.AtomicLong

class GenieAccessibilityService : AccessibilityService() {
    private val ids = AtomicLong(0L)
    private val handler = Handler(Looper.getMainLooper())
    private var currentObservationId = 0L
    private var currentPackage: String? = null
    private var lastSnapshot: ScreenSnapshot? = null
    private val targets = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var automationEnabled = true
    private var pendingConfirmation: GenieAction? = null
    @Volatile var lastVerification: ActionResult? = null
        private set

    override fun onServiceConnected() {
        instance = this
        automationEnabled = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Underlying-app changes invalidate numbered targets. Genie overlay events
        // are ignored so approval can be tapped without invalidating the pending action.
        val eventPackage = event?.packageName?.toString() ?: return
        if (eventPackage == packageName) return
        if (currentPackage != null && eventPackage != currentPackage) {
            invalidateObservation()
        } else if (eventPackage == currentPackage) {
            invalidateObservation()
        }
    }

    private fun invalidateObservation() {
        currentObservationId = -1L
        lastSnapshot = null
        pendingConfirmation = null
        clearTargets()
    }

    override fun onInterrupt() {
        pendingConfirmation = null
    }

    override fun onDestroy() {
        stopAutomation()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun findTargetRoots(): List<Pair<AccessibilityWindowInfo, AccessibilityNodeInfo>> {
        val eligibleTypes = setOf(
            AccessibilityWindowInfo.TYPE_APPLICATION,
            AccessibilityWindowInfo.TYPE_INPUT_METHOD,
            AccessibilityWindowInfo.TYPE_SYSTEM
        )
        return windows
            .asSequence()
            .filter { it.type in eligibleTypes }
            .sortedByDescending { it.layer }
            .mapNotNull { window ->
                val targetRoot = window.root ?: return@mapNotNull null
                if (targetRoot.packageName?.toString() == packageName) {
                    targetRoot.recycle()
                    null
                } else {
                    window to targetRoot
                }
            }
            .toList()
    }

    private fun windowTypeName(type: Int): String = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "APPLICATION"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "KEYBOARD"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "SYSTEM"
        else -> "OTHER"
    }

    fun observeScreen(): ScreenSnapshot {
        // A fresh observation replaces all old targets and cancels any approval tied to them.
        pendingConfirmation = null
        clearTargets()
        val observedRoots = findTargetRoots()
        val primaryAppPackage = observedRoots
            .firstOrNull { it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.first.isFocused }
            ?.second?.packageName?.toString()
            ?: observedRoots.firstOrNull { it.first.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.second?.packageName?.toString()
        currentPackage = primaryAppPackage
        currentObservationId = ids.incrementAndGet()
        val elements = mutableListOf<ScreenElement>()
        val observedWindows = mutableListOf<String>()
        for ((window, windowRoot) in observedRoots) {
            val sourcePackage = windowRoot.packageName?.toString()
            observedWindows += "${windowTypeName(window.type)}: ${sourcePackage ?: "unknown"}"
            // Bound each window independently so a large app tree cannot starve the
            // keyboard or the second app in split screen.
            val windowElements = mutableListOf<ScreenElement>()
            collect(windowRoot, windowElements, 0, sourcePackage, elements.size)
            elements += windowElements
            windowRoot.recycle()
        }
        return ScreenSnapshot(
            observationId = currentObservationId,
            packageName = primaryAppPackage,
            observedAtMillis = System.currentTimeMillis(),
            elements = elements,
            observedWindows = observedWindows
        ).also { lastSnapshot = it }
    }

    private fun collect(node: AccessibilityNodeInfo, output: MutableList<ScreenElement>, depth: Int, sourcePackage: String?, idOffset: Int) {
        if (depth > 24 || output.size >= 250) return
        val rawText = node.text?.toString().orEmpty()
        val rawDescription = node.contentDescription?.toString().orEmpty()
        val rawLabel = if (rawText.isNotBlank()) rawText else rawDescription
        val label = when {
            node.isPassword -> "••••••"
            rawLabel.isNotBlank() -> rawLabel.take(180)
            else -> ""
        }
        val useful = label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable
        if (useful) {
            val id = idOffset + output.size + 1
            targets[id] = AccessibilityNodeInfo.obtain(node)
            output += ScreenElement(
                id = id,
                role = when {
                    node.isEditable -> "input"
                    node.isCheckable -> "checkable"
                    node.isScrollable -> "scrollable"
                    node.isClickable -> "button"
                    else -> "text"
                },
                label = label,
                clickable = node.isClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                sourcePackage = sourcePackage
            )
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, output, depth + 1, sourcePackage, idOffset)
            child.recycle()
        }
    }

    fun execute(action: GenieAction): ActionResult = executeInternal(action, approved = false)

    private fun executeInternal(action: GenieAction, approved: Boolean): ActionResult {
        if (!automationEnabled) return ActionResult(ActionResultCode.STOPPED, "Genie automation is stopped.")
        ActionPolicy.validate(action)?.let { return it }
        if (action.observationId != currentObservationId || lastSnapshot?.observationId != action.observationId) {
            return ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed. Observe it again before acting.")
        }
        if (action.expectedPackage != null && action.expectedPackage != currentPackage) {
            return ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed.")
        }
        val node = action.targetId?.let { targets[it] }
        if (action.type != GenieActionType.GLOBAL_BACK && node == null) {
            return ActionResult(ActionResultCode.REJECTED_TARGET, "That target is no longer available.")
        }
        if (action.type == GenieActionType.TYPE_TEXT && node?.isPassword == true) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Genie will not enter text into password fields.")
        }
        val label = node?.let { it.text?.toString() ?: it.contentDescription?.toString() }
        if (ActionPolicy.requiresConfirmation(action, label) && !approved) {
            pendingConfirmation = action
            return ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "This action needs your approval in the floating controls.")
        }
        val before = lastSnapshot
        val success = perform(action, node)
        if (!success) return ActionResult(ActionResultCode.EXECUTION_FAILED, "Android did not accept the action.")
        pendingConfirmation = null
        lastVerification = ActionResult(
            ActionResultCode.EXECUTED_PENDING_VERIFICATION,
            "Action started. Genie is checking the screen; it will not automatically retry."
        )
        handler.postDelayed({ verifyAfterAction(action, before) }, VERIFICATION_DELAY_MS)
        return lastVerification!!
    }

    private fun perform(action: GenieAction, node: AccessibilityNodeInfo?): Boolean =
        when (action.type) {
            GenieActionType.GLOBAL_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            GenieActionType.CLICK -> node?.isEnabled == true && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            GenieActionType.TYPE_TEXT -> {
                if (node?.isEditable != true || !node.isEnabled) false
                else {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }
            GenieActionType.SCROLL_FORWARD -> node?.isScrollable == true && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            GenieActionType.SCROLL_BACKWARD -> node?.isScrollable == true && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        }

    private fun verifyAfterAction(action: GenieAction, before: ScreenSnapshot?) {
        if (!automationEnabled) return
        val after = observeScreen()
        val changed = before != null && (
            before.packageName != after.packageName ||
                before.elements.map { it.role to it.label } != after.elements.map { it.role to it.label }
            )
        val verified = when (action.type) {
            GenieActionType.TYPE_TEXT -> after.elements.any { it.label == action.text || it.label.contains(action.text.orEmpty()) }
            GenieActionType.GLOBAL_BACK, GenieActionType.CLICK,
            GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD -> changed
        }
        lastVerification = if (verified) {
            ActionResult(ActionResultCode.VERIFIED, "The screen changed as expected. Check the current screen before continuing.")
        } else {
            ActionResult(ActionResultCode.VERIFICATION_UNCERTAIN, "The action was accepted, but its result could not be confirmed. No retry was made.")
        }
        Toast.makeText(this, lastVerification?.message, Toast.LENGTH_SHORT).show()
    }

    fun pendingActionSummary(): String {
        val action = pendingConfirmation ?: return "No action is waiting for approval."
        val label = action.targetId?.let { targets[it] }?.let {
            it.text?.toString()?.takeIf { value -> value.isNotBlank() }
                ?: it.contentDescription?.toString()?.takeIf { value -> value.isNotBlank() }
        }.orEmpty()
        return "App: ${currentPackage ?: "unknown"}\nAction: ${action.type.name}\nTarget: ${label.ifBlank { "Unlabelled control" }}"
    }

    fun approvePendingAction(): ActionResult {
        val action = pendingConfirmation
            ?: return ActionResult(ActionResultCode.REJECTED_INPUT, "There is no action waiting for approval.")
        pendingConfirmation = null
        return executeInternal(action, approved = true)
    }

    fun stopAutomation() {
        automationEnabled = false
        pendingConfirmation = null
        handler.removeCallbacksAndMessages(null)
        clearTargets()
    }

    fun resumeAutomation() {
        automationEnabled = true
    }

    private fun clearTargets() {
        targets.values.forEach { runCatching { it.recycle() } }
        targets.clear()
    }

    companion object {
        private const val VERIFICATION_DELAY_MS = 650L
        @Volatile private var instance: GenieAccessibilityService? = null
        fun current(): GenieAccessibilityService? = instance
        fun approveFromOverlay(): ActionResult {
            val service = instance ?: return ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
            return service.approvePendingAction()
        }
        fun pendingSummary(): String =
            instance?.pendingActionSummary() ?: "Genie screen observation is unavailable."
        fun stopFromOverlay() {
            instance?.stopAutomation()
        }
    }
}
