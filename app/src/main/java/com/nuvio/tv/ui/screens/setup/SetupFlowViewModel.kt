package com.nuvio.tv.ui.screens.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.local.AppOnboardingDataStore
import com.nuvio.tv.data.local.ExperienceModeDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.SetupProgressDataStore
import com.nuvio.tv.domain.model.ExperienceMode
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.SetupFlow
import com.nuvio.tv.domain.model.SetupFlowAction
import com.nuvio.tv.domain.model.SetupFlowState
import com.nuvio.tv.domain.model.SetupStep
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Drives the first-run setup: which step is showing, and what finishing it saves.
 *
 * Every move is persisted, so a flow abandoned half way reopens on the same step. Finishing
 * applies the shown layout (the default when the step was skipped), keeps an existing experience
 * choice or sets the full one when there is none, and marks the old first-launch sign-in screen as
 * seen because the setup's account step replaced it.
 */
@HiltViewModel
class SetupFlowViewModel @Inject constructor(
    private val setupProgressDataStore: SetupProgressDataStore,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val experienceModeDataStore: ExperienceModeDataStore,
    private val appOnboardingDataStore: AppOnboardingDataStore
) : ViewModel() {

    private val _state = MutableStateFlow<SetupFlowState?>(null)

    /** The current step; null until the saved state has been read. */
    val state: StateFlow<SetupFlowState?> = _state.asStateFlow()

    private val _selectedLayout = MutableStateFlow(HomeLayout.MODERN)

    /** The layout the app uses now (MODERN on a fresh install); the layout step starts on it. */
    val selectedLayout: StateFlow<HomeLayout> = _selectedLayout.asStateFlow()

    private val _finished = MutableStateFlow(false)
    val finished: StateFlow<Boolean> = _finished.asStateFlow()

    private var completing = false

    init {
        viewModelScope.launch {
            val saved = setupProgressDataStore.snapshot.first().saved
            _state.value = SetupFlow.start(saved)
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.selectedLayout.collect { _selectedLayout.value = it }
        }
    }

    fun continueStep() = move(SetupFlowAction.Continue)

    fun skipStep() = move(SetupFlowAction.Skip)

    fun back() {
        val current = _state.value ?: return
        _state.value = SetupFlow.advance(current, SetupFlowAction.Back)
    }

    /** Applies the layout chosen on the last step and ends the setup. */
    fun finishWith(layout: HomeLayout) {
        if (completing) return
        completing = true
        viewModelScope.launch {
            layoutPreferenceDataStore.setLayout(layout)
            if (experienceModeDataStore.mode.first() == null) {
                experienceModeDataStore.setMode(ExperienceMode.ADVANCED)
            }
            appOnboardingDataStore.setHasSeenAuthQrOnFirstLaunch(true)
            // Written last: if the process dies mid-way, the setup resumes on the layout step.
            setupProgressDataStore.save(SetupFlowState(SetupStep.Layout, completed = true))
            _finished.value = true
        }
    }

    private fun move(action: SetupFlowAction) {
        val current = _state.value ?: return
        val next = SetupFlow.advance(current, action)
        if (next.completed) {
            finishWith(_selectedLayout.value)
            return
        }
        _state.value = next
        viewModelScope.launch { setupProgressDataStore.save(next) }
    }
}
