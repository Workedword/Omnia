package com.nuvio.tv.domain.model

/**
 * The five steps of the first-run setup, in the order they are shown.
 *
 * Kept free of Android types so the order, skip and resume rules can be tested as plain Kotlin.
 */
enum class SetupStep {
    Welcome,
    Account,
    Addons,
    LiveTv,
    Layout;

    companion object {
        /** A stored step name, or [Welcome] for anything unknown (including a first launch). */
        fun fromStored(value: String?): SetupStep =
            entries.firstOrNull { it.name == value } ?: Welcome
    }
}

/** Where the setup is: the step in front of the user, and whether they have finished it. */
data class SetupFlowState(
    val step: SetupStep = SetupStep.Welcome,
    val completed: Boolean = false
)

/** What the user did with the step in front of them. */
enum class SetupFlowAction { Continue, Skip, Back }

/**
 * The setup's order, its skip rule and its resume rule.
 *
 * Continue and Skip both move on; the difference is only in what the screen saves besides
 * advancing (the layout step applies the layout shown). Back moves one step back and never past
 * the first step. A completed flow is never restarted.
 */
object SetupFlow {

    val steps: List<SetupStep> = SetupStep.entries

    val totalSteps: Int get() = steps.size

    /** The step to open with, from what was saved. Nothing saved, or a finished flow, starts at the top. */
    fun start(saved: SetupFlowState?): SetupFlowState =
        if (saved == null || saved.completed) SetupFlowState() else saved

    /** The next state after an action on [state]. The last step's Continue or Skip completes the flow. */
    fun advance(state: SetupFlowState, action: SetupFlowAction): SetupFlowState = when (action) {
        SetupFlowAction.Continue, SetupFlowAction.Skip -> {
            val index = steps.indexOf(state.step)
            if (index >= steps.lastIndex) state.copy(completed = true)
            else state.copy(step = steps[index + 1])
        }
        SetupFlowAction.Back -> {
            val index = steps.indexOf(state.step)
            state.copy(step = steps[(index - 1).coerceAtLeast(0)])
        }
    }

    /**
     * Whether the first-run setup should be shown.
     *
     * An install that already chose a home layout predates this flow (it went through the old
     * choose-your-experience pair), so it keeps its settings and is never sent through setup. A
     * flow that is already complete never runs again, even for a newly created profile that has no
     * layout of its own yet.
     */
    fun shouldRun(saved: SetupFlowState?, hasChosenLayout: Boolean?): Boolean =
        hasChosenLayout == false && saved?.completed != true
}
