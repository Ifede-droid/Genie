package com.ifede.genie.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenieTaskEngineTest {
    private class FakeExecutor : GenieTaskExecutor {
        val commands = mutableListOf<GenieCommand>()
        var pending: ((ActionResult) -> Unit)? = null
        var approval: ((ActionResult) -> Unit)? = null
        override fun execute(command: GenieCommand, completion: (ActionResult) -> Unit) { commands += command; pending = completion }
        override fun approvePending(completion: (ActionResult) -> Unit) { approval = completion }
        fun finish(code: ActionResultCode = ActionResultCode.VERIFIED) { val cb = pending ?: approval ?: error("No callback"); pending = null; approval = null; cb(ActionResult(code, code.name)) }
        fun requestApproval() { val cb = pending ?: error("No action"); pending = null; cb(ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "approval")) }
    }
    @Test fun runsCommandsSequentiallyAfterVerification() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val progress = mutableListOf<GenieTaskProgress>()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, progress::add)
        val plan = GenieTaskPlan("t1", "test", listOf(GenieCommand.Back, GenieCommand.Wait(50), GenieCommand.Observe))
        assertTrue(engine.start(plan)); queue.removeFirst().invoke(); assertEquals(listOf(GenieCommand.Back), executor.commands)
        executor.finish(); assertEquals(1, queue.size); queue.removeFirst().invoke(); assertEquals(1, queue.size)
        queue.removeFirst().invoke(); assertEquals(listOf(GenieCommand.Back, GenieCommand.Observe), executor.commands)
        executor.finish(); assertEquals(GenieTaskState.COMPLETED, engine.currentState())
    }
    @Test fun pausesForApprovalAndResumesAfterApprovalVerification() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("t2", "approval", listOf(GenieCommand.Back))); queue.removeFirst().invoke(); executor.requestApproval()
        assertEquals(GenieTaskState.WAITING_FOR_APPROVAL, engine.currentState()); assertTrue(engine.approvePending())
        executor.finish(); assertEquals(GenieTaskState.COMPLETED, engine.currentState())
    }
    @Test fun stopsOnUncertainVerificationAndDoesNotRunLaterCommands() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("t3", "uncertain", listOf(GenieCommand.Back, GenieCommand.Observe))); queue.removeFirst().invoke()
        executor.finish(ActionResultCode.VERIFICATION_UNCERTAIN); assertEquals(GenieTaskState.FAILED, engine.currentState()); assertTrue(queue.isEmpty())
    }
    @Test fun rejectsEmptyAndOversizedPlans() {
        val engine = GenieTaskEngine({ _, _ -> }, FakeExecutor(), {})
        assertFalse(engine.start(GenieTaskPlan("bad", "empty", emptyList())))
        val commands = List(GenieCommandLanguage.MAX_COMMANDS + 1) { GenieCommand.Back }
        assertFalse(engine.start(GenieTaskPlan("big", "large", commands)))
    }
    @Test fun appendsNewCommandsWhileWaitingForFreshScreenDecision() {
        val queue = ArrayDeque<() -> Unit>()
        val executor = FakeExecutor()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("t4", "continued", listOf(GenieCommand.Observe)))
        queue.removeFirst().invoke()
        assertTrue(engine.append(listOf(GenieCommand.Back)))
        executor.finish()
        queue.removeFirst().invoke()
        assertEquals(listOf(GenieCommand.Observe, GenieCommand.Back), executor.commands)
    }

    @Test fun duplicateCompletionCannotSkipTheNextCommand() {
        val queue = ArrayDeque<() -> Unit>()
        val executor = FakeExecutor()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("duplicate", "ignore duplicate callbacks", listOf(GenieCommand.Back, GenieCommand.Home)))
        queue.removeFirst().invoke()
        val callback = executor.pending ?: error("Expected first command callback")
        val verified = ActionResult(ActionResultCode.VERIFIED, "verified")
        callback(verified)
        callback(verified)
        assertEquals(1, queue.size)
        queue.removeFirst().invoke()
        assertEquals(listOf(GenieCommand.Back, GenieCommand.Home), executor.commands)
        assertEquals(GenieTaskState.RUNNING, engine.currentState())
    }

    @Test fun rejectsCommandsPlannedAfterObserve() {
        val engine = GenieTaskEngine({ _, _ -> }, FakeExecutor(), {})
        assertFalse(engine.start(GenieTaskPlan("stale", "stale target plan", listOf(GenieCommand.Observe, GenieCommand.Tap(2)))))
    }

    @Test fun executorExceptionFailsTaskInsteadOfLeavingItRunning() {
        val queue = ArrayDeque<() -> Unit>()
        val executor = object : GenieTaskExecutor {
            override fun execute(command: GenieCommand, completion: (ActionResult) -> Unit) {
                throw IllegalStateException("test failure")
            }
            override fun approvePending(completion: (ActionResult) -> Unit) {}
        }
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        assertTrue(engine.start(GenieTaskPlan("throws", "executor exception", listOf(GenieCommand.Back))))
        queue.removeFirst().invoke()
        assertEquals(GenieTaskState.FAILED, engine.currentState())
    }

    @Test fun lateVerificationCallbackCannotResumeCancelledTask() {
        val queue = ArrayDeque<() -> Unit>()
        val executor = FakeExecutor()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("late", "cancel during action", listOf(GenieCommand.Back, GenieCommand.Observe)))
        queue.removeFirst().invoke()
        val late = executor.pending ?: error("Expected pending verification")
        engine.cancel()
        late(ActionResult(ActionResultCode.VERIFIED, "late result"))
        assertEquals(GenieTaskState.CANCELLED, engine.currentState())
        assertTrue(queue.isEmpty())
    }

    @Test fun cancellationPreventsQueuedCommandsFromStarting() {
        val queue = ArrayDeque<() -> Unit>()
        val executor = FakeExecutor()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        engine.start(GenieTaskPlan("t5", "cancel", listOf(GenieCommand.Back)))
        engine.cancel()
        queue.removeFirst().invoke()
        assertEquals(GenieTaskState.CANCELLED, engine.currentState())
        assertTrue(executor.commands.isEmpty())
    }

}