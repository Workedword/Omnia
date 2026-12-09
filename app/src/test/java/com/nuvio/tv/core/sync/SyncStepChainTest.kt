package com.nuvio.tv.core.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncStepChainTest {

    @Test
    fun profileSettingsThrowsAndAddonsStillPull() = runBlocking {
        val ran = mutableListOf<String>()

        val report = SyncStepChain.run(
            logTag = "SyncStepChainTest",
            steps = listOf(
                "profile_settings" to {
                    ran += "profile_settings"
                    throw IllegalStateException("profile settings unavailable")
                },
                "addons" to { ran += "addons" }
            )
        )

        assertEquals(listOf("profile_settings", "addons"), ran)
        assertEquals(listOf("profile_settings"), report.failedSteps)
        assertFalse(report.isComplete)
        val failure = report.failureOrNull()
        assertNotNull(failure)
        assertEquals(listOf("profile_settings"), failure!!.failedSteps)
    }

    @Test
    fun everyStepRunsAndACompleteChainHasNoFailure() = runBlocking {
        val ran = mutableListOf<String>()

        val report = SyncStepChain.run(
            logTag = "SyncStepChainTest",
            steps = listOf(
                "profile_settings" to { ran += "profile_settings" },
                "addons" to { ran += "addons" },
                "plugins" to { ran += "plugins" }
            )
        )

        assertEquals(listOf("profile_settings", "addons", "plugins"), ran)
        assertTrue(report.isComplete)
        assertNull(report.failureOrNull())
    }
}
