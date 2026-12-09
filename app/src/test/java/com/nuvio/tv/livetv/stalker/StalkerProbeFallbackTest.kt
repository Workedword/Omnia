package com.nuvio.tv.livetv.stalker

import com.nuvio.stalker.StalkerError
import com.nuvio.stalker.StalkerException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StalkerProbeFallbackTest {
    @Test fun retryableCachedRejectionFallsThroughToFreshProbe() = runBlocking {
        var retired = false
        var fresh = false
        val result = StalkerGateway.probeWithCachedFallback<String>(
            cached = { throw StalkerException(StalkerError.DEVICE_AUTH_REQUIRED) },
            onRetryable = { retired = true },
            fresh = {
                fresh = true
                "MAG322"
            },
        )
        assertEquals("MAG322", result)
        assertTrue(retired)
        assertTrue(fresh)
    }

    @Test fun terminalCachedRejectionStopsBeforeFreshProbe() = runBlocking {
        var fresh = false
        val failure = assertFailsWith<StalkerException> {
            StalkerGateway.probeWithCachedFallback<String>(
                cached = { throw StalkerException(StalkerError.ACCOUNT_BLOCKED) },
                onRetryable = {},
                fresh = {
                    fresh = true
                    "MAG322"
                },
            )
        }
        assertEquals(StalkerError.ACCOUNT_BLOCKED, failure.error)
        assertFalse(fresh)
    }

    @Test fun successfulCachedProbeSkipsFreshProbe() = runBlocking {
        var fresh = false
        val result = StalkerGateway.probeWithCachedFallback<String>(
            cached = { "MAG254" },
            onRetryable = {},
            fresh = {
                fresh = true
                "MAG322"
            },
        )
        assertEquals("MAG254", result)
        assertFalse(fresh)
    }
}
