package com.ifede.genie.core

enum class GenieTaskState { CREATED, RUNNING, WAITING_FOR_APPROVAL, RECOVERING, COMPLETED, FAILED, CANCELLED }
data class GenieTaskPlan(val id: String, val goal: String, val commands: List<GenieCommand>)
data class GenieTaskProgress(val taskId: String, val goal: String, val state: GenieTaskState, val currentStep: Int, val totalSteps: Int, val message: String)
interface GenieTaskExecutor {
    fun execute(command: GenieCommand, completion: (ActionResult) -> Unit)
    fun approvePending(completion: (ActionResult) -> Unit)
}

/** Sequential runner: one completion is accepted per command, and actions must be verified before continuing. */
class GenieTaskEngine(
    private val schedule: (Long, () -> Unit) -> Unit,
    private val executor: GenieTaskExecutor,
    private val onProgress: (GenieTaskProgress) -> Unit
) {
    private var plan: GenieTaskPlan? = null
    private var index = 0
    private var state = GenieTaskState.CREATED
    private var generation = 0L
    private var stepSequence = 0L
    private var inFlightStep: Long? = null

    @Synchronized fun start(task: GenieTaskPlan): Boolean {
        if (task.id.isBlank() || task.goal.isBlank() || !isValidSegment(task.commands)) return false
        if (state == GenieTaskState.RUNNING || state == GenieTaskState.WAITING_FOR_APPROVAL) return false
        plan = task
        index = 0
        generation++
        inFlightStep = null
        state = GenieTaskState.RUNNING
        publish("Task started.")
        val token = generation
        schedule(0L) { runNext(token) }
        return true
    }

    @Synchronized fun cancel() {
        if (state in setOf(GenieTaskState.COMPLETED, GenieTaskState.FAILED, GenieTaskState.CANCELLED, GenieTaskState.CREATED)) return
        generation++
        inFlightStep = null
        state = GenieTaskState.CANCELLED
        publish("Task cancelled. No further commands will run.")
    }

    @Synchronized fun approvePending(): Boolean {
        if (state != GenieTaskState.WAITING_FOR_APPROVAL || inFlightStep != null) return false
        val token = generation
        val stepToken = ++stepSequence
        inFlightStep = stepToken
        state = GenieTaskState.RUNNING
        publish("Approval received. Waiting for verification.")
        try {
            executor.approvePending { result -> handleResult(token, stepToken, result) }
        } catch (error: Exception) {
            handleResult(token, stepToken, ActionResult(ActionResultCode.EXECUTION_FAILED, error.message ?: "Approval execution failed."))
        }
        return true
    }

    @Synchronized fun append(commands: List<GenieCommand>): Boolean {
        val active = plan ?: return false
        if (state != GenieTaskState.RUNNING || active.commands.lastOrNull() == GenieCommand.End ||
            !isValidSegment(commands) || active.commands.size + commands.size > MAX_TASK_COMMANDS) return false
        plan = active.copy(commands = active.commands + commands)
        publish("Task plan updated with " + commands.size + " additional command(s).")
        return true
    }

    @Synchronized fun currentState(): GenieTaskState = state

    private fun runNext(token: Long) {
        val command: GenieCommand
        val stepToken: Long
        synchronized(this) {
            if (token != generation || state != GenieTaskState.RUNNING || inFlightStep != null) return
            val active = plan ?: return
            if (index >= active.commands.size) {
                state = GenieTaskState.COMPLETED
                publish("All commands completed.")
                return
            }
            command = active.commands[index]
            if (command == GenieCommand.End) {
                state = GenieTaskState.COMPLETED
                publish("Task ended by plan.")
                return
            }
            if (command is GenieCommand.Wait) {
                publish("Waiting for " + command.durationMs + " ms.")
                index++
                schedule(command.durationMs) { runNext(token) }
                return
            }
            stepToken = ++stepSequence
            inFlightStep = stepToken
            publish("Executing command " + (index + 1) + " of " + active.commands.size + ".")
        }
        try {
            executor.execute(command) { result -> handleResult(token, stepToken, result) }
        } catch (error: Exception) {
            handleResult(token, stepToken, ActionResult(ActionResultCode.EXECUTION_FAILED, error.message ?: "Command execution failed."))
        }
    }

    private fun handleResult(token: Long, stepToken: Long, result: ActionResult) {
        synchronized(this) {
            // An executor can race or accidentally call completion more than once.
            // Accept only the first result for the exact in-flight step.
            if (token != generation || state != GenieTaskState.RUNNING || inFlightStep != stepToken) return
            inFlightStep = null
            when (result.code) {
                ActionResultCode.SUCCESS, ActionResultCode.VERIFIED -> {
                    index++
                    val active = plan ?: return
                    if (index >= active.commands.size) {
                        state = GenieTaskState.COMPLETED
                        publish("All commands completed and verified.")
                    } else {
                        publish("Command " + index + " verified. Preparing the next command.")
                        schedule(120L) { runNext(token) }
                    }
                }
                ActionResultCode.CONFIRMATION_REQUIRED -> {
                    state = GenieTaskState.WAITING_FOR_APPROVAL
                    publish("Command " + (index + 1) + " needs your approval. Task paused.")
                }
                ActionResultCode.STOPPED -> {
                    state = GenieTaskState.CANCELLED
                    publish(result.message)
                }
                else -> {
                    state = GenieTaskState.RECOVERING
                    publish("Command failed: " + result.message)
                    state = GenieTaskState.FAILED
                    publish("Task stopped. Later commands were not executed.")
                }
            }
        }
    }

    private fun isValidSegment(commands: List<GenieCommand>): Boolean {
        if (commands.isEmpty() || commands.size > GenieCommandLanguage.MAX_COMMANDS) return false
        val endIndex = commands.indexOfFirst { it == GenieCommand.End }
        if (endIndex >= 0 && endIndex != commands.lastIndex) return false
        val observeIndex = commands.indexOfFirst { it == GenieCommand.Observe }
        // OBSERVE must end a Gemini segment. Commands after it were planned from an older screen.
        if (observeIndex >= 0 && observeIndex != commands.lastIndex) return false
        return true
    }

    private fun publish(message: String) {
        val active = plan ?: return
        onProgress(GenieTaskProgress(active.id, active.goal, state, (index + 1).coerceAtMost(active.commands.size), active.commands.size, message))
    }

    companion object { const val MAX_TASK_COMMANDS = 64 }
}