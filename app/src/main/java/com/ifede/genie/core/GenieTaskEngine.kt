package com.ifede.genie.core

enum class GenieTaskState { CREATED, RUNNING, WAITING_FOR_APPROVAL, RECOVERING, COMPLETED, FAILED, CANCELLED }

data class GenieTaskPlan(val id: String, val goal: String, val steps: List<GenieAction>)

data class GenieTaskProgress(val taskId: String, val goal: String, val state: GenieTaskState, val currentStep: Int, val totalSteps: Int, val message: String)

interface GenieTaskExecutor {
    fun execute(action: GenieAction, completion: (ActionResult) -> Unit)
    fun approvePending(completion: (ActionResult) -> Unit)
}

/** Sequential runner: a step must be verified before the next step can start. */
class GenieTaskEngine(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val executor: GenieTaskExecutor,
    private val onProgress: (GenieTaskProgress) -> Unit,
    private val stepGapMs: Long = 120L
) {
    private var plan: GenieTaskPlan? = null
    private var stepIndex = 0
    private var state = GenieTaskState.CREATED
    private var generation = 0L

    @Synchronized fun start(task: GenieTaskPlan): Boolean {
        if (task.id.isBlank() || task.goal.isBlank() || task.steps.isEmpty() || task.steps.size > MAX_STEPS) return false
        if (state == GenieTaskState.RUNNING || state == GenieTaskState.WAITING_FOR_APPROVAL) return false
        plan = task; stepIndex = 0; generation++; state = GenieTaskState.RUNNING
        publish("Task started.")
        val token = generation
        schedule(0L) { executeCurrent(token) }
        return true
    }

    @Synchronized fun cancel() {
        if (state in setOf(GenieTaskState.COMPLETED, GenieTaskState.FAILED, GenieTaskState.CANCELLED, GenieTaskState.CREATED)) return
        generation++; state = GenieTaskState.CANCELLED
        publish("Task cancelled. No further steps will run.")
    }

    @Synchronized fun approvePending(): Boolean {
        if (state != GenieTaskState.WAITING_FOR_APPROVAL) return false
        val token = generation; state = GenieTaskState.RUNNING
        publish("Approval received. Waiting for the action to finish.")
        executor.approvePending { result -> handleResult(token, result) }
        return true
    }

    @Synchronized fun currentState(): GenieTaskState = state

    private fun executeCurrent(token: Long) {
        val action: GenieAction
        synchronized(this) {
            if (token != generation || state != GenieTaskState.RUNNING) return
            val activePlan = plan ?: return
            if (stepIndex >= activePlan.steps.size) { state = GenieTaskState.COMPLETED; publish("All " + activePlan.steps.size + " steps completed and verified."); return }
            action = activePlan.steps[stepIndex]
            publish("Executing step " + (stepIndex + 1) + " of " + activePlan.steps.size + ".")
        }
        executor.execute(action) { result -> handleResult(token, result) }
    }

    private fun handleResult(token: Long, result: ActionResult) {
        synchronized(this) {
            if (token != generation || state != GenieTaskState.RUNNING) return
            when (result.code) {
                ActionResultCode.SUCCESS, ActionResultCode.VERIFIED -> {
                    stepIndex++; val activePlan = plan ?: return
                    if (stepIndex >= activePlan.steps.size) { state = GenieTaskState.COMPLETED; publish("All " + activePlan.steps.size + " steps completed and verified.") }
                    else { publish("Step " + stepIndex + " verified. Preparing the next step."); schedule(stepGapMs) { executeCurrent(token) } }
                }
                ActionResultCode.CONFIRMATION_REQUIRED -> { state = GenieTaskState.WAITING_FOR_APPROVAL; publish("Step " + (stepIndex + 1) + " needs your approval. The task is paused.") }
                ActionResultCode.STOPPED -> { state = GenieTaskState.CANCELLED; publish(result.message) }
                ActionResultCode.EXECUTED_PENDING_VERIFICATION -> { state = GenieTaskState.FAILED; publish("Executor returned before verification completed. Task stopped to prevent unsafe chaining.") }
                else -> { state = GenieTaskState.RECOVERING; publish("Step " + (stepIndex + 1) + " failed: " + result.message); state = GenieTaskState.FAILED; publish("Task stopped. No later steps were executed.") }
            }
        }
    }

    private fun publish(message: String) {
        val activePlan = plan ?: return
        onProgress(GenieTaskProgress(activePlan.id, activePlan.goal, state, (stepIndex + 1).coerceAtMost(activePlan.steps.size), activePlan.steps.size, message))
    }

    companion object { const val MAX_STEPS = 8 }
}