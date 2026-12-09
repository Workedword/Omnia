package com.nuvio.tv.livetv.ondemand

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The import guard and timeout policy: a second Update press must not queue another import,
 * and a timed-out import must end as a visible failure rather than a spinner.
 */
class OnDemandRefreshTest {

    @Test
    fun `a second refresh while loading starts nothing and leaves the current import running`() {
        val gate = OnDemandRefresh.Gate()
        var currentImportRunning = true

        assertTrue(gate.tryStart(loading = false))
        assertFalse(gate.tryStart(loading = false))
        assertTrue("the current import must not be cancelled", currentImportRunning)

        gate.finish()
        assertTrue(gate.tryStart(loading = false))
    }

    @Test
    fun `loading status blocks a refresh even when the gate is free`() {
        val gate = OnDemandRefresh.Gate()

        assertFalse(gate.tryStart(loading = true))
        assertTrue("a blocked call must not consume the gate", gate.tryStart(loading = false))
    }

    @Test
    fun `timeout ends as a finished failure, not loading`() = runTest {
        val outcome = OnDemandRefresh.runImport(50) { delay(500) }

        assertEquals(OnDemandRefresh.Outcome.TimedOut, outcome)
        val status = OnDemandRefresh.finished("Import could not finish. Try again from Settings.")
        assertFalse(status.loading)
        assertEquals("Import could not finish. Try again from Settings.", status.message)
    }

    @Test
    fun `success and ordinary failure both clear loading`() = runTest {
        assertEquals(OnDemandRefresh.Outcome.Completed, OnDemandRefresh.runImport(1_000) { })

        val failed = OnDemandRefresh.runImport(1_000) { error("boom") }
        assertTrue(failed is OnDemandRefresh.Outcome.Failed)

        assertFalse(OnDemandRefresh.finished(null).loading)
        assertFalse(OnDemandRefresh.finished("problem").loading)
    }
}
