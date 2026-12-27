package com.ifede.genie.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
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
    private var currentObservationId = 0L
    private var currentPackage: String? = null
    private val targets = mutableMapOf<Int, AccessibilityNodeInfo>()
    private var automationEnabled = true
    private var pendingConfirmation: GenieAction? = null

    override fun onServiceConnected() {
        instance = this
        automationEnabled = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Observation is intentionally on-demand. Events do not transmit screen content.
    }

    override fun onInterrupt() {
        pendingConfirmation = null
    }

    override fun onDestroy() {
        stopAutomation()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun observeScreen(): ScreenSnapshot {
        targets.values.forEach { it.recycle() }
        targets.clear()
        val root = rootInActiveWindow
        val packageName = root?.packageName?.toString()
        currentPackage = packageName
        currentObservationId = ids.incrementAndGet()
        val elements = mutableListOf<ScreenElement>()
        if (root != null) collect(root, elements, 0)
        root?.recycle()
        return ScreenSnapshot(
            observationId = currentObservationId,
            packageName = packageName,
            observedAtMillis = System.currentTimeMillis(),
            elements = elements
        )
    }

    private fun collect(node: AccessibilityNodeInfo, output: MutableList<ScreenElement>, depth: Int) {
        if (depth > 24 || output.size >= 250) return
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        val label = (if (text.isNotBlank()) text else description).take(180)
        val useful = label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable
        if (useful) {
            val id = output.size + 1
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
                scrollable = node.isScrollable
            )
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collect(child, output, depth + 1)
            child.recycle()
        }
    }

    fun execute(action: GenieAction, confirmed: Boolean = false): ActionResult {
        if (!automationEnabled) return ActionResult(ActionResultCode.STOPPED, "Genie automation is stopped.")
        ActionPolicy.validate(action)?.let { return it }
        if (action.observationId != currentObservationId) {
            return ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed. Observe it again before acting.")
        }
        if (action.expectedPackage != null && action.expectedPackage != currentPackage) {
            return ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed.")
        }
        val node = action.targetId?.let { targets[it] }
        if (action.type != GenieActionType.GLOBAL_BACK && node == null) {
            return ActionResult(ActionResultCode.REJECTED_TARGET, "That target is no longer available.")
        }
        val label = node?.let { it.text?.toString() ?: it.contentDescription?.toString() }
        if (ActionPolicy.requiresConfirmation(action, label) && !confirmed) {
            pendingConfirmation = action
            return ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "This action needs your approval.")
        }
        return perform(action, node)
    }

    private fun perform(action: GenieAction, node: AccessibilityNodeInfo?): ActionResult {
        val success = when (action.type) {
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
        pendingConfirmation = null
        return if (success) {
            ActionResult(ActionResultCode.SUCCESS, "Action accepted. Re-observe the screen to verify the result.")
        } else {
            ActionResult(ActionResultCode.EXECUTION_FAILED, "Android did not accept the action.")
        }
    }

    fun approvePendingAction(): ActionResult {
        val action = pendingConfirmation
            ?: return ActionResult(ActionResultCode.REJECTED_INPUT, "There is no action waiting for approval.")
        return execute(action, confirmed = true)
    }

    fun stopAutomation() {
        automationEnabled = false
        pendingConfirmation = null
        targets.values.forEach { it.recycle() }
        targets.clear()
    }

    fun resumeAutomation() {
        automationEnabled = true
    }

    companion object {
        @Volatile private var instance: GenieAccessibilityService? = null
        fun current(): GenieAccessibilityService? = instance
        fun approveFromOverlay(): ActionResult {
            val service = instance ?: return ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
            return service.approvePendingAction()
        }
        fun stopFromOverlay() {
            instance?.stopAutomation()
        }
    }
}
