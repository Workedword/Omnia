package com.nuvio.tv.ui.screens.setup

import com.nuvio.tv.domain.model.SetupFlow
import com.nuvio.tv.domain.model.SetupFlowAction
import com.nuvio.tv.domain.model.SetupFlowState
import com.nuvio.tv.domain.model.SetupStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFlowTest {

    @Test
    fun a_first_launch_starts_at_welcome_and_a_half_finished_setup_resumes_where_it_stopped() {
        assertEquals(SetupStep.Welcome, SetupFlow.start(saved = null).step)
        assertEquals(SetupStep.Welcome, SetupFlow.start(SetupFlowState()).step)

        assertEquals(SetupStep.Addons, SetupFlow.start(SetupFlowState(SetupStep.Addons)).step)
        assertEquals(SetupStep.Layout, SetupFlow.start(SetupFlowState(SetupStep.Layout)).step)
    }

    @Test
    fun steps_advance_in_the_order_welcome_account_addons_live_tv_layout() {
        var state = SetupFlow.start(saved = null)
        assertEquals(SetupStep.Welcome, state.step)

        val visited = mutableListOf(state.step)
        repeat(SetupFlow.steps.size - 1) {
            state = SetupFlow.advance(state, SetupFlowAction.Continue)
            visited += state.step
        }

        assertEquals(
            listOf(
                SetupStep.Welcome,
                SetupStep.Account,
                SetupStep.Addons,
                SetupStep.LiveTv,
                SetupStep.Layout
            ),
            visited
        )
        assertFalse(state.completed)
    }

    @Test
    fun skip_moves_to_the_next_step_and_the_last_step_completes() {
        SetupFlow.steps.forEach { step ->
            val next = SetupFlow.advance(SetupFlowState(step), SetupFlowAction.Skip)
            if (step == SetupStep.Layout) {
                assertTrue(next.completed)
            } else {
                assertEquals(SetupFlow.steps[SetupFlow.steps.indexOf(step) + 1], next.step)
                assertFalse(next.completed)
            }
        }
    }

    @Test
    fun continue_on_the_last_step_completes_the_setup() {
        val done = SetupFlow.advance(SetupFlowState(SetupStep.Layout), SetupFlowAction.Continue)
        assertTrue(done.completed)
    }

    @Test
    fun back_returns_one_step_and_stops_at_the_first() {
        assertEquals(
            SetupStep.Addons,
            SetupFlow.advance(SetupFlowState(SetupStep.LiveTv), SetupFlowAction.Back).step
        )
        assertEquals(
            SetupStep.Welcome,
            SetupFlow.advance(SetupFlowState(SetupStep.Welcome), SetupFlowAction.Back).step
        )
    }

    @Test
    fun a_completed_setup_does_not_run_again_even_without_a_layout() {
        val saved = SetupFlowState(SetupStep.Layout, completed = true)
        assertFalse(SetupFlow.shouldRun(saved, hasChosenLayout = false))
        assertFalse(SetupFlow.shouldRun(saved, hasChosenLayout = true))
        // A never-started flow on an install that already chose a layout is not sent through it.
        assertFalse(SetupFlow.shouldRun(saved = null, hasChosenLayout = true))
        // Until both reads are in, nothing is shown rather than a wrong first step.
        assertFalse(SetupFlow.shouldRun(saved = null, hasChosenLayout = null))
    }

    @Test
    fun a_fresh_install_or_an_unfinished_setup_runs_it() {
        assertTrue(SetupFlow.shouldRun(saved = null, hasChosenLayout = false))
        assertTrue(
            SetupFlow.shouldRun(
                SetupFlowState(SetupStep.LiveTv),
                hasChosenLayout = false
            )
        )
    }
}
