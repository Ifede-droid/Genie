package com.ifede.genie.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ifede.genie.accessibility.GenieAccessibilityService
import com.ifede.genie.ai.ProposedAction
import com.ifede.genie.ai.ReasoningReply
import com.ifede.genie.core.ScreenSnapshot
import com.ifede.genie.core.GenieAction
import com.ifede.genie.core.ActionResult
import com.ifede.genie.core.ActionResultCode
import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.GenieScreenDescription
import com.ifede.genie.core.GenieCommand
import com.ifede.genie.core.GenieTaskEngine
import com.ifede.genie.core.GenieTaskExecutor
import com.ifede.genie.core.GenieTaskPlan
import com.ifede.genie.core.GenieTaskProgress
import com.ifede.genie.core.GenieTaskState
import com.ifede.genie.speech.VoiceSessionController
import com.ifede.genie.speech.ScreenSnapshotProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: GenieCharacterView? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var voiceBadge: TextView? = null
    private var voiceBadgeParams: WindowManager.LayoutParams? = null
    private var voiceStatusView: TextView? = null
    private var voiceResultView: TextView? = null
    private var voiceController: VoiceSessionController? = null
    private var voiceState = "Idle"
    private var latestVoiceMessage = "Tap the character to start a voice session."
    private var latestProposal = ""
    private class TaskRunContext(
        val id: String,
        val goal: String,
        var snapshot: ScreenSnapshot
    ) {
        val progressLog = mutableListOf<String>()
    }

    private var taskEngine: GenieTaskEngine? = null
    private var taskObservationSnapshot: ScreenSnapshot? = null
    private var activeTaskGoal: String = ""
    private val taskProgressLog = mutableListOf<String>()
    private var lastDisplayedSnapshot: ScreenSnapshot? = null
    private var travelAnimator: ValueAnimator? = null
    private var lastManualMoveAt = 0L
    private var touchMoved = false
    private var longPressTriggered = false
    private var startX = 0
    private var startY = 0
    private var touchX = 0f
    private var touchY = 0f
    private val longPressRunnable = Runnable {
        if (!touchMoved && bubble != null) {
            longPressTriggered = true
            togglePanel()
        }
    }
    private val autoTravel = object : Runnable {
        override fun run() {
            if (bubble == null || panel != null || travelAnimator?.isRunning == true) {
                handler.postDelayed(this, 9000L)
                return
            }
            if (System.currentTimeMillis() - lastManualMoveAt < 10000L) {
                handler.postDelayed(this, 9000L)
                return
            }
            moveBubbleAutomatically()
            handler.postDelayed(this, 15000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        ScreenSnapshotProvider.current = { captureSnapshotOnMainThread() }
        voiceController = VoiceSessionController(this, object : VoiceSessionController.Listener {
            override fun onState(state: String) {
                voiceState = state
                bubble?.setVoiceState(state)
                updateVoiceBadge()
                updatePanelVoiceStatus()
            }

            override fun onReply(reply: ReasoningReply, snapshot: ScreenSnapshot): String {
                latestVoiceMessage = reply.say
                latestProposal = ""
                if (reply.kind == "cancel") {
                    cancelActiveTask()
                    latestProposal = "Task cancelled by voice request."
                    updatePanelVoiceStatus()
                    return latestVoiceMessage
                }
                if (reply.kind == "task" && reply.commands.isNotEmpty()) {
                    val taskMessage = startTask(reply, snapshot)
                    updatePanelVoiceStatus()
                    return taskMessage
                }
                if (reply.action != null) {
                    val service = GenieAccessibilityService.current()
                    val result = if (service == null) {
                        ActionResult(ActionResultCode.SERVICE_UNAVAILABLE, "Accessibility service is unavailable.")
                    } else {
                        // Visual coordinates are bound to the exact observation/frame Gemini saw.
                        // Do not refresh and silently reuse those coordinates on a different frame.
                        if (reply.action.type == GenieActionType.TAP_AT) {
                            val freshCheck = service.observeForReasoning()
                            if (!sameScreenState(snapshot, freshCheck) || service.latestScreenJpeg(30_000L) == null) {
                                ActionResult(ActionResultCode.REJECTED_TARGET, "The visual frame or screen observation is stale. Observe again before tapping.")
                            } else {
                                executeVoiceAction(service, GenieAction(
                                    type = GenieActionType.TAP_AT,
                                    tapX = reply.action.tapX,
                                    tapY = reply.action.tapY,
                                    tapDescription = reply.action.tapDescription,
                                    observationId = snapshot.observationId,
                                    expectedPackage = snapshot.packageName
                                ))
                            }
                        } else {
                        // Re-observe immediately before execution. A model response may arrive
                        // after the app has changed; only remap a unique matching target.
                        val fresh = service.observeScreen()
                        if (fresh.packageName != snapshot.packageName) {
                            ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed while Genie was reasoning. Please try again.")
                        } else if (!sameScreenState(snapshot, fresh)) {
                            ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed while Gemini was reasoning. Genie needs a fresh request before acting.")
                        } else if (reply.action.type in setOf(GenieActionType.GLOBAL_BACK, GenieActionType.GLOBAL_HOME)) {
                            executeVoiceAction(service, GenieAction(
                                type = reply.action.type,
                                observationId = fresh.observationId,
                                expectedPackage = fresh.packageName
                            ))
                        } else if (reply.action.type == GenieActionType.SWIPE) {
                            executeVoiceAction(service, GenieAction(
                                type = GenieActionType.SWIPE,
                                swipeStartX = reply.action.swipeStartX,
                                swipeStartY = reply.action.swipeStartY,
                                swipeEndX = reply.action.swipeEndX,
                                swipeEndY = reply.action.swipeEndY,
                                swipeDurationMs = reply.action.swipeDurationMs,
                                observationId = fresh.observationId,
                                expectedPackage = fresh.packageName
                            ))
                        } else {
                            val oldTarget = snapshot.elements.firstOrNull { it.id == reply.action.targetId }
                            val matches = if (oldTarget == null) emptyList() else fresh.elements.filter { candidate ->
                                candidate.sourcePackage == fresh.packageName &&
                                    candidate.role == oldTarget.role &&
                                    candidate.label == oldTarget.label &&
                                    when (reply.action.type) {
                                        GenieActionType.CLICK -> candidate.clickable
                                        GenieActionType.TAP_AT, GenieActionType.GLOBAL_HOME -> false
                                        GenieActionType.TYPE_TEXT -> candidate.editable
                                        GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD -> candidate.scrollable
                                        GenieActionType.SWIPE, GenieActionType.GLOBAL_BACK -> false
                                    }
                            }
                            // Accessibility IDs are deterministic for an unchanged tree.
                            // Prefer the same ID when it still describes the same control;
                            // otherwise accept only one exact semantic match.
                            val resolvedTarget = matches.firstOrNull { it.id == reply.action.targetId }
                                ?: matches.singleOrNull()
                            if (resolvedTarget == null) {
                                val reason = if (matches.isEmpty()) {
                                    "Gemini's target is no longer present in the current screen observation."
                                } else {
                                    "Several controls match Gemini's target; Genie needs a fresh, unambiguous target."
                                }
                                ActionResult(ActionResultCode.REJECTED_TARGET, "$reason No action was taken.")
                            } else {
                                executeVoiceAction(service, GenieAction(
                                    type = reply.action.type,
                                    targetId = resolvedTarget.id,
                                    text = reply.action.text,
                                    observationId = fresh.observationId,
                                    expectedPackage = fresh.packageName
                                ))
                            }
                        }
                        }
                    }
                    latestProposal = result.message
                    if (result.code == ActionResultCode.CONFIRMATION_REQUIRED) {
                        latestVoiceMessage = "This action needs your on-screen approval."
                    } else if (result.code == ActionResultCode.EXECUTED_PENDING_VERIFICATION) {
                        latestVoiceMessage = "Action sent. Genie is checking the screen."
                    } else {
                        latestVoiceMessage = result.message
                    }
                }
                updatePanelVoiceStatus()
                return latestVoiceMessage
            }

            override fun onError(message: String) {
                latestVoiceMessage = message
                latestProposal = ""
                updatePanelVoiceStatus()
                Toast.makeText(this@OverlayService, message, Toast.LENGTH_LONG).show()
            }
        })
        showBubble()
        handler.postDelayed(autoTravel, 12000L)
    }

    private fun sameScreenState(expected: ScreenSnapshot, actual: ScreenSnapshot): Boolean {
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

    private fun executeVoiceAction(
        service: GenieAccessibilityService,
        action: GenieAction
    ): ActionResult {
        return service.execute(action) { result ->
            handler.post {
                latestProposal = result.message
                latestVoiceMessage = when (result.code) {
                    ActionResultCode.EXECUTED_PENDING_VERIFICATION -> "Action sent. Genie is checking the screen."
                    ActionResultCode.CONFIRMATION_REQUIRED -> "This action needs your on-screen approval."
                    else -> result.message
                }
                updatePanelVoiceStatus()
                if (result.code != ActionResultCode.EXECUTED_PENDING_VERIFICATION) {
                    voiceController?.speakTaskStatus(result.message)
                }
            }
        }
    }

    private fun startTask(reply: ReasoningReply, snapshot: ScreenSnapshot): String {
        val service = GenieAccessibilityService.current()
        if (service == null) {
            latestProposal = "Task was not started: accessibility service is unavailable."
            return latestProposal
        }
        cancelActiveTask()
        val plan = GenieTaskPlan(
            id = "task-" + System.currentTimeMillis(),
            goal = reply.heard,
            commands = reply.commands
        )
        val context = TaskRunContext(plan.id, plan.goal, snapshot)
        activeTaskGoal = reply.heard
        taskObservationSnapshot = snapshot
        taskProgressLog.clear()

        lateinit var engine: GenieTaskEngine
        engine = GenieTaskEngine(
            schedule = { delay, block -> handler.postDelayed(block, delay) },
            executor = object : GenieTaskExecutor {
                override fun execute(command: GenieCommand, completion: (ActionResult) -> Unit) {
                    executeTaskCommand(service, command, completion, context, engine)
                }
                override fun approvePending(completion: (ActionResult) -> Unit) {
                    if (taskEngine === engine) service.approvePendingAction(completion)
                    else completion(ActionResult(ActionResultCode.STOPPED, "This task was replaced."))
                }
            },
            onProgress = { progress ->
                handler.post {
                    if (taskEngine !== engine) return@post
                    context.progressLog += progress.message
                    while (context.progressLog.size > 20) context.progressLog.removeAt(0)
                    taskProgressLog.clear()
                    taskProgressLog.addAll(context.progressLog)
                    latestVoiceMessage = progress.message
                    latestProposal = "Task: ${progress.goal}\nProgress: ${progress.currentStep}/${progress.totalSteps}\nState: ${progress.state}"
                    if (progress.state == GenieTaskState.COMPLETED || progress.state == GenieTaskState.FAILED || progress.state == GenieTaskState.WAITING_FOR_APPROVAL) {
                        voiceController?.speakTaskStatus(progress.message)
                    }
                    updatePanelVoiceStatus()
                }
            }
        )
        taskEngine = engine
        if (!engine.start(plan)) {
            latestProposal = "Genie could not start this task plan."
            return latestProposal
        }
        latestProposal = "Task: ${reply.heard}\nCommands: ${reply.commands.size}\nState: RUNNING"
        return "Starting the task. Genie will verify each step and ask Gemini for fresh instructions when the screen needs re-evaluation."
    }

    private fun executeTaskCommand(
        service: GenieAccessibilityService,
        command: GenieCommand,
        completion: (ActionResult) -> Unit,
        context: TaskRunContext,
        engine: GenieTaskEngine
    ) {
        if (taskEngine !== engine || engine.currentState() != GenieTaskState.RUNNING) {
            completion(ActionResult(ActionResultCode.STOPPED, "This task is no longer active."))
            return
        }
        if (command == GenieCommand.Observe) {
            val fresh = service.observeScreen()
            context.snapshot = fresh
            taskObservationSnapshot = fresh
            val progressContext = context.progressLog.takeLast(12).joinToString("\n")
                .ifBlank { "The task has started. Continue from the current screen and do not repeat completed work." }
            val accepted = voiceController?.continueTask(
                context.goal, progressContext, fresh,
                onResult = { nextReply, nextSnapshot ->
                    if (taskEngine !== engine || engine.currentState() != GenieTaskState.RUNNING) {
                        null
                    } else {
                        context.snapshot = nextSnapshot
                        taskObservationSnapshot = nextSnapshot
                        when (nextReply.kind) {
                            "task" -> {
                                if (engine.append(nextReply.commands)) {
                                    completion(ActionResult(ActionResultCode.VERIFIED, "Gemini planned the next task segment."))
                                } else {
                                    completion(ActionResult(ActionResultCode.EXECUTION_FAILED, "Gemini returned no usable next commands or the task command limit was reached."))
                                }
                                null
                            }
                            "action" -> {
                                val nextCommand = nextReply.action?.let(::commandFromProposedAction)
                                if (nextCommand != null && engine.append(listOf(nextCommand))) {
                                    completion(ActionResult(ActionResultCode.VERIFIED, "Gemini planned the next action."))
                                } else {
                                    completion(ActionResult(ActionResultCode.EXECUTION_FAILED, "Gemini returned an invalid next action."))
                                }
                                null
                            }
                            "done" -> {
                                if (engine.append(listOf(GenieCommand.End))) {
                                    completion(ActionResult(ActionResultCode.VERIFIED, "Gemini confirmed the task is complete."))
                                } else {
                                    completion(ActionResult(ActionResultCode.EXECUTION_FAILED, "Could not close the completed task."))
                                }
                                null
                            }
                            else -> {
                                latestVoiceMessage = nextReply.say
                                engine.cancel()
                                updatePanelVoiceStatus()
                                completion(ActionResult(ActionResultCode.STOPPED, nextReply.say))
                                nextReply.say
                            }
                        }
                    }
                },
                onFailure = { message ->
                    if (taskEngine === engine && engine.currentState() == GenieTaskState.RUNNING) {
                        completion(ActionResult(ActionResultCode.EXECUTION_FAILED, "Task continuation failed: " + message))
                    }
                }
            ) ?: false
            if (!accepted && taskEngine === engine && engine.currentState() == GenieTaskState.RUNNING) {
                completion(ActionResult(ActionResultCode.EXECUTION_FAILED, "Genie could not request the next task step."))
            }
            return
        }

        val sourceSnapshot = context.snapshot
        val type: GenieActionType
        val targetId: Int?
        val text: String?
        var tapX: Int? = null
        var tapY: Int? = null
        var tapDescription: String? = null
        var swipeStartX: Int? = null
        var swipeStartY: Int? = null
        var swipeEndX: Int? = null
        var swipeEndY: Int? = null
        var swipeDurationMs: Int? = null
        when (command) {
            is GenieCommand.Tap -> { type = GenieActionType.CLICK; targetId = command.targetId; text = null }
            is GenieCommand.TapAt -> {
                type = GenieActionType.TAP_AT; targetId = null; text = null
                tapX = command.x; tapY = command.y; tapDescription = command.description
            }
            is GenieCommand.TypeText -> { type = GenieActionType.TYPE_TEXT; targetId = command.targetId; text = command.text }
            is GenieCommand.ScrollForward -> { type = GenieActionType.SCROLL_FORWARD; targetId = command.targetId; text = null }
            is GenieCommand.ScrollBackward -> { type = GenieActionType.SCROLL_BACKWARD; targetId = command.targetId; text = null }
            is GenieCommand.Swipe -> {
                type = GenieActionType.SWIPE; targetId = null; text = null
                swipeStartX = command.startX; swipeStartY = command.startY
                swipeEndX = command.endX; swipeEndY = command.endY; swipeDurationMs = command.durationMs
            }
            GenieCommand.Back -> { type = GenieActionType.GLOBAL_BACK; targetId = null; text = null }
            GenieCommand.Home -> { type = GenieActionType.GLOBAL_HOME; targetId = null; text = null }
            is GenieCommand.Wait, GenieCommand.Observe, GenieCommand.End -> {
                completion(ActionResult(ActionResultCode.SUCCESS, "Command completed.")); return
            }
        }
        if (command is GenieCommand.TapAt) {
            val freshCheck = service.observeForReasoning()
            if (!sameScreenState(sourceSnapshot, freshCheck) || service.latestScreenJpeg(30_000L) == null) {
                completion(ActionResult(ActionResultCode.REJECTED_INPUT, "Visual coordinate tap rejected because its exact screen frame or observation is stale."))
                return
            }
            service.execute(
                GenieAction(
                    type = type, targetId = null, text = null,
                    tapX = tapX, tapY = tapY, tapDescription = tapDescription,
                    observationId = sourceSnapshot.observationId,
                    expectedPackage = sourceSnapshot.packageName
                ),
                completion
            )
            return
        }
        val fresh = service.observeScreen()
        if (fresh.packageName != sourceSnapshot.packageName) {
            completion(ActionResult(ActionResultCode.REJECTED_PACKAGE, "The active app changed. Task paused; an OBSERVE command is required before continuing."))
            return
        }
        if (!sameScreenState(sourceSnapshot, fresh)) {
            completion(ActionResult(ActionResultCode.REJECTED_TARGET, "The screen changed since the last OBSERVE. Task paused; request fresh GSDL before continuing."))
            return
        }
        val resolvedTargetId = if (targetId == null) null else {
            val original = sourceSnapshot.elements.firstOrNull { it.id == targetId }
            if (original == null) {
                completion(ActionResult(ActionResultCode.REJECTED_TARGET, "Task target was not present in the current task observation."))
                return
            }
            val matches = fresh.elements.filter { candidate ->
                candidate.sourcePackage == fresh.packageName && candidate.visible && candidate.enabled &&
                    candidate.role == original.role && candidate.label == original.label &&
                    when (type) {
                        GenieActionType.CLICK -> candidate.clickable
                        GenieActionType.TYPE_TEXT -> candidate.editable
                        GenieActionType.SCROLL_FORWARD, GenieActionType.SCROLL_BACKWARD -> candidate.scrollable
                        else -> false
                    }
            }
            (matches.firstOrNull { it.id == targetId } ?: matches.singleOrNull())?.id
                ?: run {
                    completion(ActionResult(ActionResultCode.REJECTED_TARGET, "Task target is no longer uniquely visible. Task stopped rather than guessing."))
                    return
                }
        }
        service.execute(
            GenieAction(
                type = type, targetId = resolvedTargetId, text = text,
                tapX = tapX, tapY = tapY, tapDescription = tapDescription,
                swipeStartX = swipeStartX, swipeStartY = swipeStartY,
                swipeEndX = swipeEndX, swipeEndY = swipeEndY,
                swipeDurationMs = swipeDurationMs,
                observationId = fresh.observationId, expectedPackage = fresh.packageName
            ),
            completion
        )
    }

    private fun commandFromProposedAction(action: ProposedAction): GenieCommand? {
        return when (action.type) {
            GenieActionType.CLICK -> action.targetId?.let { GenieCommand.Tap(it) }
            GenieActionType.TAP_AT -> {
                val x = action.tapX ?: return null
                val y = action.tapY ?: return null
                val description = action.tapDescription ?: return null
                GenieCommand.TapAt(x, y, description)
            }
            GenieActionType.TYPE_TEXT -> action.targetId?.let { id -> action.text?.let { GenieCommand.TypeText(id, it) } }
            GenieActionType.SCROLL_FORWARD -> action.targetId?.let { GenieCommand.ScrollForward(it) }
            GenieActionType.SCROLL_BACKWARD -> action.targetId?.let { GenieCommand.ScrollBackward(it) }
            GenieActionType.SWIPE -> {
                val sx = action.swipeStartX ?: return null
                val sy = action.swipeStartY ?: return null
                val ex = action.swipeEndX ?: return null
                val ey = action.swipeEndY ?: return null
                val duration = action.swipeDurationMs ?: return null
                GenieCommand.Swipe(sx, sy, ex, ey, duration)
            }
            GenieActionType.GLOBAL_BACK -> GenieCommand.Back
            GenieActionType.GLOBAL_HOME -> GenieCommand.Home
        }
    }

    private fun startAsForeground() {
        val channelId = "genie_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Genie controls", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("Genie is ready")
                .setContentText("Voice controls are active. Tap the character to stop at any time.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Genie is ready")
                .setContentText("Floating controls are active.")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build()
        }
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                41, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            Build.VERSION.SDK_INT >= 30 -> startForeground(
                41, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            else -> startForeground(41, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun showBubble() {
        val view = GenieCharacterView(this).apply {
            elevation = 12f
            setOnClickListener { toggleVoiceSession() }
        }
        val params = WindowManager.LayoutParams(
            dp(72), dp(72), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(180) }

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    travelAnimator?.cancel()
                    view.setTraversal(false, 0)
                    lastManualMoveAt = System.currentTimeMillis()
                    touchMoved = false
                    longPressTriggered = false
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.setTraversal(false, 0)
                    handler.removeCallbacks(longPressRunnable)
                    val moved = touchMoved || abs(event.rawX - touchX) > dp(8).toFloat() || abs(event.rawY - touchY) > dp(8).toFloat()
                    if (!moved && !longPressTriggered) view.performClick()
                    else lastManualMoveAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > dp(8).toFloat() || abs(dy) > dp(8).toFloat()) {
                        touchMoved = true
                        handler.removeCallbacks(longPressRunnable)
                        view.setTraversal(true, if (dx < 0) -1 else 1)
                    }
                    params.x = (startX + dx).roundToInt()
                    params.y = (startY + dy).roundToInt()
                    clampBubble(params)
                    runCatching { windowManager.updateViewLayout(view, params) }
                    updateVoiceBadgePosition()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.setTraversal(false, 0)
                    handler.removeCallbacks(longPressRunnable)
                    touchMoved = false
                    longPressTriggered = false
                    true
                }
                else -> false
            }
        }
        windowManager.addView(view, params)
        bubble = view
        bubbleParams = params
        showVoiceBadge()
    }

    private fun showVoiceBadge() {
        val badge = TextView(this).apply {
            text = voiceState
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xE6262235.toInt())
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), 0xFF8B6AE8.toInt())
            }
            elevation = 14f
        }
        val params = WindowManager.LayoutParams(
            dp(82), dp(20), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        windowManager.addView(badge, params)
        voiceBadge = badge
        voiceBadgeParams = params
        updateVoiceBadgePosition()
    }

    private fun updateVoiceBadge() {
        voiceBadge?.text = voiceState
    }

    private fun updateVoiceBadgePosition() {
        val bubbleLayout = bubbleParams ?: return
        val badge = voiceBadge ?: return
        val params = voiceBadgeParams ?: return
        params.x = bubbleLayout.x - dp(5)
        params.y = bubbleLayout.y + dp(68)
        runCatching { windowManager.updateViewLayout(badge, params) }
    }

    private fun cancelActiveTask() {
        taskEngine?.cancel()
        GenieAccessibilityService.cancelPendingFromOverlay()
    }

    private fun toggleVoiceSession() {
        if (voiceController?.isActive() == true) cancelActiveTask()
        voiceController?.toggle()
    }

    private fun captureSnapshotOnMainThread(): ScreenSnapshot? {
        if (Looper.myLooper() == Looper.getMainLooper()) return GenieAccessibilityService.current()?.observeScreen()
        val latch = CountDownLatch(1)
        var snapshot: ScreenSnapshot? = null
        handler.post {
            snapshot = GenieAccessibilityService.current()?.observeScreen()
            latch.countDown()
        }
        return if (latch.await(2, TimeUnit.SECONDS)) snapshot else null
    }

    private fun formatProposal(action: ProposedAction): String {
        val target = action.targetId?.let { "target #$it" } ?: "global Back"
        return "Proposed action: ${action.type.name.replace('_', ' ')} • $target. Not executed."
    }

    private fun clampBubble(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        params.x = params.x.coerceIn(0, (metrics.widthPixels - dp(72)).coerceAtLeast(0))
        params.y = params.y.coerceIn(dp(24), (metrics.heightPixels - dp(96)).coerceAtLeast(dp(24)))
    }

    private fun moveBubbleAutomatically() {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val maxX = (screenWidth - dp(72)).coerceAtLeast(dp(8))
        val nextX = if (params.x > maxX / 2) dp(10) else maxX - dp(10)
        val startX = params.x
        val startY = params.y
        val nextY = (startY + if (startY < resources.displayMetrics.heightPixels / 2) dp(34) else -dp(34))
            .coerceIn(dp(24), (resources.displayMetrics.heightPixels - dp(110)).coerceAtLeast(dp(24)))
        val direction = if (nextX >= startX) 1 else -1
        view.setTraversal(true, direction)
        travelAnimator?.cancel()
        travelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1350L
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                params.x = (startX + (nextX - startX) * fraction).roundToInt()
                params.y = (startY + (nextY - startY) * fraction).roundToInt()
                runCatching { windowManager.updateViewLayout(view, params) }
                updateVoiceBadgePosition()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    view.setTraversal(false, 0)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    view.setTraversal(false, 0)
                }
            })
            start()
        }
    }

    private fun togglePanel() {
        if (panel != null) { removePanel(); return }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(9), dp(11), dp(9))
            setBackgroundColor(Color.rgb(28, 25, 43))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "GENIE  •  $voiceState"
            textSize = 15f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, dp(32), 1f))
        header.addView(makeButton("×") { removePanel() })
        root.addView(header)
        voiceStatusView = TextView(this).apply {
            text = "Voice: $voiceState\nTap the character to start or stop. Long-press to open this panel."
            textSize = 11f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(3), 0, dp(5))
        }
        root.addView(voiceStatusView)
        voiceResultView = TextView(this).apply {
            text = buildVoiceResultText()
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(0, dp(2), 0, dp(7))
        }
        root.addView(voiceResultView)

        val results = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(7), dp(6), dp(7), dp(8))
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
            text = "Tap Observe current screen to collect readable controls."
        }
        val resultsScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(results)
        }
        root.addView(resultsScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(132)
        ))

        val copyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        copyRow.addView(makeButton("Copy all") {
            copyText(results.text.toString(), "Observation copied")
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        copyRow.addView(makeButton("Copy window") {
            val snap = lastDisplayedSnapshot
            val text = snap?.let { snapshot ->
                snapshot.elements.filter { it.sourceWindowId == snapshot.observedWindows.firstOrNull { w -> w.packageName == snapshot.packageName }?.windowId }
                    .joinToString("\n") { "[" + it.id + "] " + it.role + ": " + it.label }
            }.orEmpty()
            if (text.isBlank()) Toast.makeText(this, "No focused-app elements to copy.", Toast.LENGTH_SHORT).show()
            else copyText(text, "Focused app copied")
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(copyRow)
        root.addView(makeButton("Observe current screen") {
            val service = GenieAccessibilityService.current()
            if (service == null) {
                Toast.makeText(this, "Enable Genie screen observation first.", Toast.LENGTH_LONG).show()
            } else {
                val snapshot = service.observeScreen()
                lastDisplayedSnapshot = snapshot
                results.text = formatSnapshot(snapshot)
                resultsScroll.post { resultsScroll.scrollTo(0, 0) }
            }
        })
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(makeButton("Approve") {
            val activeTask = taskEngine
            if (activeTask != null && activeTask.currentState() == GenieTaskState.WAITING_FOR_APPROVAL) {
                activeTask.approvePending()
            } else {
                val result = GenieAccessibilityService.approveFromOverlay()
                Toast.makeText(this@OverlayService, result.message, Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, dp(36), 1f))
        actionRow.addView(makeButton("Stop") {
            cancelActiveTask()
            voiceController?.stop()
            GenieAccessibilityService.stopFromOverlay()
            Toast.makeText(this@OverlayService, "Genie voice and automation stopped.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(36), 1f))
        root.addView(actionRow)

        val params = WindowManager.LayoutParams(
            minOf(dp(292), (resources.displayMetrics.widthPixels - dp(20)).coerceAtLeast(dp(220))),
            minOf(dp(430), (resources.displayMetrics.heightPixels - dp(70)).coerceAtLeast(dp(250))),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10)
            y = minOf(dp(175), (resources.displayMetrics.heightPixels - height - dp(24)).coerceAtLeast(dp(8)))
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        windowManager.addView(root, params)
        panel = root
        panelParams = params
    }

    private fun buildVoiceResultText(): String = buildString {
        append(latestVoiceMessage)
        if (latestProposal.isNotBlank()) append("\n\n").append(latestProposal)
    }

    private fun updatePanelVoiceStatus() {
        voiceStatusView?.text = "Voice: $voiceState\nTap the character to start or stop. Long-press to open this panel."
        voiceResultView?.text = buildVoiceResultText()
    }

    private fun formatSnapshot(snapshot: ScreenSnapshot): String =
        GenieScreenDescription.describe(snapshot)

    private fun copyText(value: String, message: String) {
        if (value.isBlank()) {
            Toast.makeText(this, "Nothing to copy yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Genie observation", value))
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            minHeight = dp(38)
            setPadding(dp(5), 0, dp(5), 0)
            setOnClickListener { action() }
        }

    private fun removePanel() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        panelParams = null
        voiceStatusView = null
        voiceResultView = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            voiceController?.stop()
            GenieAccessibilityService.stopFromOverlay()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        travelAnimator?.cancel()
        cancelActiveTask()
        voiceController?.shutdown()
        ScreenSnapshotProvider.current = { null }
        removePanel()
        voiceBadge?.let { runCatching { windowManager.removeView(it) } }
        voiceBadge = null
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val ACTION_STOP = "com.ifede.genie.action.STOP_OVERLAY" }
}
