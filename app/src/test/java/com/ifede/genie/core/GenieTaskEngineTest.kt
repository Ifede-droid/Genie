package com.ifede.genie.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenieTaskEngineTest {
    private class FakeExecutor : GenieTaskExecutor {
        val actions = mutableListOf<GenieAction>()
        var pending: ((ActionResult) -> Unit)? = null
        var approval: ((ActionResult) -> Unit)? = null
        override fun execute(action: GenieAction, completion: (ActionResult) -> Unit) { actions += action; pending = completion }
        override fun approvePending(completion: (ActionResult) -> Unit) { approval = completion }
        fun finish(code: ActionResultCode = ActionResultCode.VERIFIED) { val cb = pending ?: approval ?: error("No callback"); pending = null; approval = null; cb(ActionResult(code, code.name)) }
        fun requestApproval() { val cb = pending ?: error("No action"); pending = null; cb(ActionResult(ActionResultCode.CONFIRMATION_REQUIRED, "approval")) }
    }
    @Test fun executesStepsSequentiallyOnlyAfterVerification() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val progress = mutableListOf<GenieTaskProgress>()
        val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, progress::add)
        val first = GenieAction(type = GenieActionType.GLOBAL_BACK, observationId = 1)
        val second = GenieAction(type = GenieActionType.SWIPE, observationId = 1, swipeStartX = 500, swipeStartY = 800, swipeEndX = 500, swipeEndY = 200, swipeDurationMs = 300)
        assertTrue(engine.start(GenieTaskPlan("t1", "test", listOf(first, second))))
        queue.removeFirst().invoke(); assertEquals(1, executor.actions.size); assertTrue(queue.isEmpty())
        executor.finish(); assertEquals(1, queue.size); queue.removeFirst().invoke(); assertEquals(2, executor.actions.size)
        executor.finish(); assertEquals(GenieTaskState.COMPLETED, engine.currentState()); assertEquals(GenieTaskState.COMPLETED, progress.last().state)
    }
    @Test fun pausesForApprovalAndResumesOnlyAfterApprovalCompletes() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        val action = GenieAction(type = GenieActionType.GLOBAL_BACK, observationId = 1)
        engine.start(GenieTaskPlan("t2", "approval test", listOf(action))); queue.removeFirst().invoke(); executor.requestApproval()
        assertEquals(GenieTaskState.WAITING_FOR_APPROVAL, engine.currentState()); assertTrue(engine.approvePending())
        executor.finish(); assertEquals(GenieTaskState.COMPLETED, engine.currentState())
    }
    @Test fun stopsAfterUncertainVerificationAndDoesNotRunLaterSteps() {
        val queue = ArrayDeque<() -> Unit>(); val executor = FakeExecutor(); val engine = GenieTaskEngine({ _, block -> queue.addLast(block) }, executor, {})
        val action = GenieAction(type = GenieActionType.GLOBAL_BACK, observationId = 1)
        engine.start(GenieTaskPlan("t3", "uncertain test", listOf(action, action))); queue.removeFirst().invoke()
        executor.finish(ActionResultCode.VERIFICATION_UNCERTAIN); assertEquals(GenieTaskState.FAILED, engine.currentState()); assertTrue(queue.isEmpty()); assertEquals(1, executor.actions.size)
    }
    @Test fun rejectsEmptyAndOversizedPlans() {
        val engine = GenieTaskEngine({ _, _ -> }, FakeExecutor(), {})
        assertFalse(engine.start(GenieTaskPlan("bad", "empty", emptyList())))
        val actions = List(GenieTaskEngine.MAX_STEPS + 1) { GenieAction(type = GenieActionType.GLOBAL_BACK, observationId = 1) }
        assertFalse(engine.start(GenieTaskPlan("big", "too many", actions)))
    }
}