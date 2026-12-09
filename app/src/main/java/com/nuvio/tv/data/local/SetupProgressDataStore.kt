package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.domain.model.SetupFlowState
import com.nuvio.tv.domain.model.SetupStep
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A read of the saved setup. [loaded] is false only while the file is still being read, so the
 * app can tell "first launch, nothing saved" apart from "not read yet".
 */
data class SetupProgressSnapshot(
    val loaded: Boolean,
    val saved: SetupFlowState?
)

private val Context.firstRunSetupDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "first_run_setup",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * Where the first-run setup stopped, so abandoning it resumes on the same step instead of
 * starting over. This is app-wide rather than per-profile: setup runs before a profile is chosen.
 */
@Singleton
class SetupProgressDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.firstRunSetupDataStore
    private val stepKey = stringPreferencesKey("step")
    private val completedKey = booleanPreferencesKey("completed")

    /** The saved state once read; [SetupProgressSnapshot.saved] is null when setup never started. */
    val snapshot: Flow<SetupProgressSnapshot> = dataStore.data.map { prefs ->
        val started = prefs[stepKey] != null || prefs[completedKey] != null
        SetupProgressSnapshot(
            loaded = true,
            saved = if (started) {
                SetupFlowState(
                    step = SetupStep.fromStored(prefs[stepKey]),
                    completed = prefs[completedKey] ?: false
                )
            } else {
                null
            }
        )
    }

    suspend fun save(state: SetupFlowState) {
        dataStore.edit { prefs ->
            prefs[stepKey] = state.step.name
            prefs[completedKey] = state.completed
        }
    }
}
