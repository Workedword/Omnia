package com.nuvio.tv.livetv.restore

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class OkHttpPortalRestoreTransportTest {

    @Test
    fun `redirects are not followed`() = runTest {
        MockWebServer().use { origin -> MockWebServer().use { target ->
            origin.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", target.url("/stolen")),
            )
            target.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

            val response = transport().execute(
                PortalRestoreRequest("GET", origin.url("/functions/v1/iptv-config").toString(), auth(), null),
            )

            assertEquals(302, response.code)
            assertEquals(0, target.requestCount)
            assertEquals("", response.body.toString(Charsets.UTF_8))
        } }
    }

    @Test
    fun `a client configured to follow redirects is rejected`() {
        val following = OkHttpClient.Builder().followRedirects(true).build()
        assertThrows(IllegalArgumentException::class.java) {
            OkHttpPortalRestoreTransport(following)
        }
    }

    @Test
    fun `at most one byte past the cap is read`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("x".repeat(PORTAL_RESTORE_MAX_BODY_BYTES + 100)),
            )
            val response = transport().execute(
                PortalRestoreRequest("GET", server.url("/functions/v1/iptv-config").toString(), auth(), null),
            )
            assertEquals(PORTAL_RESTORE_MAX_BODY_BYTES + 1, response.body.size)
        }
    }

    @Test
    fun `an empty 204 stays empty`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(204))
            val response = transport().execute(
                PortalRestoreRequest("DELETE", server.url("/functions/v1/iptv-config").toString(), auth(), null),
            )
            assertEquals(204, response.code)
            assertTrue(response.body.isEmpty())
        }
    }

    private fun transport() = OkHttpPortalRestoreTransport(
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(10, TimeUnit.SECONDS)
            .build(),
    )

    private fun auth() = mapOf(
        "Authorization" to "Bearer fixture-bearer",
        "apikey" to "fixture-apikey",
        "Cache-Control" to "no-store",
    )
}
