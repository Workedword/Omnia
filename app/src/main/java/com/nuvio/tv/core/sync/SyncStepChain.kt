package com.nuvio.tv.core.sync

import android.util.Log
import kotlinx.coroutines.CancellationException

/** One named step in a sync chain and the error that stopped it, if any. */
data class SyncStepResult(
    val name: String,
    val error: Throwable?
) {
    val succeeded: Boolean get() = error == null
}

/** Outcome of running a sync chain: which steps ran, and which of them failed. */
data class SyncChainReport(val steps: List<SyncStepResult>) {
    val failedSteps: List<String> get() = steps.filterNot { it.succeeded }.map { it.name }

    val isComplete: Boolean get() = failedSteps.isEmpty()

    fun failureOrNull(): SyncChainException? {
        if (isComplete) return null
        val firstError = steps.firstOrNull { !it.succeeded }?.error
        return SyncChainException(failedSteps, firstError)
    }
}

class SyncChainException(
    val failedSteps: List<String>,
    cause: Throwable? = null
) : Exception(
    "Sync steps failed: ${failedSteps.joinToString(", ")}",
    cause
)

/**
 * Runs sync steps independently: a failure is recorded and the next step still runs.
 *
 * Sync data is partitioned by service (profile settings, credentials, add-ons, watch state,
 * library, plugins). Running them in one try made an earlier failure silently disable every later
 * one, which is how a profile settings error could leave add-ons unimported.
 */
object SyncStepChain {

    suspend fun run(
        logTag: String,
        steps: List<Pair<String, suspend () -> Unit>>
    ): SyncChainReport {
        val results = mutableListOf<SyncStepResult>()
        for ((name, block) in steps) {
            try {
                block()
                results += SyncStepResult(name, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(logTag, "Sync step '$name' failed; continuing with the remaining steps", e)
                results += SyncStepResult(name, e)
            }
        }
        return SyncChainReport(results)
    }
}
