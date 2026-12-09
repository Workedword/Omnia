package com.nuvio.tv.livetv.restore

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Checks the synthetic server against the written contract before the client tests trust it. */
class PortalRestoreFixtureServerTest {

    @Test
    fun `authentication and unknown paths never reach a document`() {
        MockWebServer().use { server ->
            server.dispatcher = PortalRestoreFixtureServer()
            val root = PORTAL_RESTORE_PATH + "?profile_id=1"

            assertEquals(401, raw(server, "GET", root, bearer = "wrong-token").code)
            assertEquals(401, raw(server, "GET", root, apikey = "wrong-key").code)
            assertEquals(401, raw(server, "GET", root, bearer = null).code)
            assertEquals(404, raw(server, "GET", "/functions/v1/other?profile_id=1").code)
            assertEquals(404, raw(server, "GET", PORTAL_RESTORE_PATH).code)
            assertEquals(404, raw(server, "GET", root + "&profile_id=1").code)
            assertEquals(404, raw(server, "GET", PORTAL_RESTORE_PATH + "?profile_id=2").code)
        }
    }

    @Test
    fun `every documented error status returns its fixture body`() {
        MockWebServer().use { server ->
            server.dispatcher = PortalRestoreFixtureServer()
            val root = PORTAL_RESTORE_PATH + "?profile_id=1"
            val document = """{"schema_version":1,"config":{"portal_url":"https://portal.invalid"}}"""

            assertEquals(415, raw(server, "PUT", root, document, contentType = "text/plain").code)
            assertEquals(428, raw(server, "PUT", root, document).code)
            assertEquals(428, raw(server, "DELETE", root).code)
            assertEquals(400, raw(server, "PUT", root, "{", headers = mapOf("If-None-Match" to "*")).code)
            assertEquals(
                400,
                raw(
                    server,
                    "PUT",
                    root,
                    """{"schema_version":2,"config":{}}""",
                    headers = mapOf("If-None-Match" to "*"),
                ).code,
            )
            assertEquals(
                400,
                raw(
                    server,
                    "PUT",
                    root,
                    """{"schema_version":1,"config":[]}""",
                    headers = mapOf("If-None-Match" to "*"),
                ).code,
            )
            assertEquals(
                413,
                raw(
                    server,
                    "PUT",
                    root,
                    "x".repeat(PORTAL_RESTORE_MAX_BODY_BYTES + 1),
                    headers = mapOf("If-None-Match" to "*"),
                ).code,
            )

            val created = raw(server, "PUT", root, document, headers = mapOf("If-None-Match" to "*"))
            assertEquals(201, created.code)
            val etag = created.etag ?: error("create must return an ETag")

            val duplicate = raw(server, "PUT", root, document, headers = mapOf("If-None-Match" to "*"))
            assertEquals(412, duplicate.code)
            assertEquals("""{"error":"precondition_failed"}""", duplicate.body)

            val stale = raw(server, "PUT", root, document, headers = mapOf("If-Match" to "\"stale\""))
            assertEquals(412, stale.code)

            val staleDelete = raw(server, "DELETE", root, headers = mapOf("If-Match" to "\"stale\""))
            assertEquals(412, staleDelete.code)
            assertEquals(etag, raw(server, "GET", root).etag)
        }
    }

    @Test
    fun `deleted documents answer exactly like unowned profiles and recreate with a fresh etag`() {
        MockWebServer().use { server ->
            server.dispatcher = PortalRestoreFixtureServer()
            val document = """{"schema_version":1,"config":{"portal_url":"https://portal.invalid"}}"""

            val created = raw(
                server,
                "PUT",
                PORTAL_RESTORE_PATH + "?profile_id=3",
                document,
                headers = mapOf("If-None-Match" to "*"),
            )
            assertEquals(201, created.code)
            val firstEtag = created.etag ?: error("create must return an ETag")

            assertEquals(
                204,
                raw(
                    server,
                    "DELETE",
                    PORTAL_RESTORE_PATH + "?profile_id=3",
                    headers = mapOf("If-Match" to firstEtag),
                ).code,
            )
            val deleted = raw(server, "GET", PORTAL_RESTORE_PATH + "?profile_id=3")
            val unowned = raw(server, "GET", PORTAL_RESTORE_PATH + "?profile_id=9")
            assertEquals(404, deleted.code)
            assertEquals(404, unowned.code)
            assertEquals(deleted.body, unowned.body)

            val recreated = raw(
                server,
                "PUT",
                PORTAL_RESTORE_PATH + "?profile_id=3",
                document,
                headers = mapOf("If-None-Match" to "*"),
            )
            assertEquals(201, recreated.code)
            assertTrue(recreated.etag != firstEtag)
        }
    }

    private data class RawReply(
        val code: Int,
        val body: String,
        val etag: String?,
    )

    private fun raw(
        server: MockWebServer,
        method: String,
        path: String,
        body: String? = null,
        contentType: String = "application/json",
        bearer: String? = "fixture-bearer",
        apikey: String = "fixture-apikey",
        headers: Map<String, String> = emptyMap(),
    ): RawReply {
        val builder = Request.Builder().url(server.url(path)).header("apikey", apikey)
        if (bearer != null) builder.header("Authorization", "Bearer $bearer")
        headers.forEach { (name, value) -> builder.header(name, value) }
        val payload = body?.toRequestBody(contentType.toMediaType())
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
        client.newCall(builder.method(method, payload).build()).execute().use { response ->
            return RawReply(
                response.code,
                response.body?.string().orEmpty(),
                response.header("ETag"),
            )
        }
    }
}
