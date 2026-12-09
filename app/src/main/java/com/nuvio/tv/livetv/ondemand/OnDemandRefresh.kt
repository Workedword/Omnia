package com.nuvio.tv.livetv.ondemand

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The small policy pieces behind the On Demand import: one import at a time, and a bounded
 * import that ends in a visible failure instead of a spinner.
 */
internal object OnDemandRefresh {

    /**
     * One provider, one kind. The Xtream catalogue call cap is 40 minutes
     * (OnDemandRepository's catalogue client), and a large Stalker catalogue pages across
     * several calls. 45 minutes lets a legitimate import finish but ends a stalled one.
     */
    const val IMPORT_TIMEOUT_MS = 45 * 60_000L

    /** One import at a time. A second Update press must not queue another full import. */
    class Gate {
        private val inFlight = AtomicBoolean(false)

        /** False while [loading] or while an import started here is still running. */
        fun tryStart(loading: Boolean): Boolean {
            if (loading) return false
            return inFlight.compareAndSet(false, true)
        }

        fun finish() {
            inFlight.set(false)
        }
    }

    sealed interface Outcome {
        data object Completed : Outcome
        data object TimedOut : Outcome
        data class Failed(val cause: Throwable) : Outcome
    }

    /**
     * Runs [block] with a wall-clock cap. An ordinary exception is returned as [Outcome.Failed];
     * an outer cancellation is rethrown so the caller is not left thinking work completed.
     */
    suspend fun runImport(timeoutMs: Long, block: suspend () -> Unit): Outcome {
        val completed = try {
            withTimeoutOrNull(timeoutMs) {
                block()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return Outcome.Failed(e)
        }
        return if (completed == true) Outcome.Completed else Outcome.TimedOut
    }

    /** The status the UI must end on: never Loading, with the problem if there was one. */
    fun finished(problem: String?): OnDemandStatus =
        OnDemandStatus(loading = false, message = problem)
}
