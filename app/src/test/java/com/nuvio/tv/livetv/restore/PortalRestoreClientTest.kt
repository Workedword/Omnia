package com.nuvio.tv.livetv.restore

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PortalRestoreClientTest {

    @Test
    fun `create load replace delete and recreate follow the contract`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            val client = client(server)
            val first = config("document-portal.json")
            val second = config("document-replaced.json")

            val created = client.create(1, first).success()
            assertTrue(created.etag.startsWith("\"") && created.etag.endsWith("\""))
            assertEquals(first, created.document.config)

            val createRequest = fixtures.requests.single()
            assertEquals("PUT", createRequest.method)
            assertEquals("/functions/v1/iptv-config?profile_id=1", createRequest.path)
            assertEquals("Bearer fixture-bearer", createRequest.header("Authorization"))
            assertEquals("fixture-apikey", createRequest.header("apikey"))
            assertEquals("no-store", createRequest.header("Cache-Control"))
            assertEquals("application/json", createRequest.header("Content-Type"))
            assertEquals("*", createRequest.header("If-None-Match"))
            assertNull(createRequest.header("If-Match"))
            val sent = Json.parseToJsonElement(createRequest.bodyText()) as JsonObject
            assertEquals(1, (sent["schema_version"] as JsonPrimitive).int)
            assertEquals(first, sent["config"])

            val loaded = client.load(1).success()
            assertEquals(created.etag, loaded?.etag)
            assertEquals(first, loaded?.document?.config)

            val replaced = client.replace(1, second, created.etag).success()
            assertNotEquals(created.etag, replaced.etag)
            assertEquals(second, replaced.document.config)

            val stale = client.replace(1, first, created.etag).failure()
            val conflict = stale as PortalRestoreError.Conflict
            assertEquals(second, conflict.current?.document?.config)
            assertEquals(listOf("PUT", "GET"), fixtures.requests.takeLast(2).map { it.method })

            val staleDelete = client.delete(1, created.etag).failure() as PortalRestoreError.Conflict
            assertEquals(second, staleDelete.current?.document?.config)
            assertEquals(listOf("DELETE", "GET"), fixtures.requests.takeLast(2).map { it.method })

            client.delete(1, replaced.etag).success()
            assertNull(client.load(1).success())

            val recreated = client.create(1, second).success()
            assertNotEquals(replaced.etag, recreated.etag)
            assertNotEquals(created.etag, recreated.etag)

            val duplicate = client.create(1, first).failure() as PortalRestoreError.Conflict
            assertEquals(second, duplicate.current?.document?.config)
            assertEquals(listOf("PUT", "GET"), fixtures.requests.takeLast(2).map { it.method })
        }
    }

    @Test
    fun `a missing condition is refused locally and by the server`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            val client = client(server)
            val body = config("document-portal.json")

            assertEquals(PortalRestoreError.PreconditionRequired, client.replace(1, body, "").failure())
            assertEquals(PortalRestoreError.PreconditionRequired, client.replace(1, body, "W/\"v1\"").failure())
            assertEquals(PortalRestoreError.PreconditionRequired, client.delete(1, " ").failure())
            assertTrue(fixtures.requests.isEmpty())

            val transport = OkHttpPortalRestoreTransport(http())
            val url = server.url(PORTAL_RESTORE_PATH + "?profile_id=1").toString()
            val missing = transport.execute(
                PortalRestoreRequest(
                    "PUT",
                    url,
                    authHeaders() + mapOf("Content-Type" to "application/json"),
                    bodyText(body).toByteArray(),
                ),
            )
            assertEquals(428, missing.code)
            assertEquals("""{"error":"precondition_required"}""", missing.body.toString(Charsets.UTF_8))

            val noMatch = transport.execute(
                PortalRestoreRequest("DELETE", url, authHeaders(), null),
            )
            assertEquals(428, noMatch.code)
        }
    }

    @Test
    fun `wrong profile and deleted config are indistinguishable`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            val client = client(server)
            val body = config("document-portal.json")

            assertTrue(client.load(2).success() == null)
            assertTrue(client.load(9).success() == null)
            assertEquals(PortalRestoreError.NotFound, client.create(2, body).failure())

            client.create(1, body).success()
            val transport = OkHttpPortalRestoreTransport(http())
            val root = server.url(PORTAL_RESTORE_PATH).toString()
            suspend fun get(profile: Int) = transport.execute(
                PortalRestoreRequest("GET", "$root?profile_id=$profile", authHeaders(), null),
            )
            val wrongProfile = get(2)
            val neverExisted = get(9)
            assertEquals(404, wrongProfile.code)
            assertEquals(404, neverExisted.code)
            assertEquals(
                wrongProfile.body.toString(Charsets.UTF_8),
                neverExisted.body.toString(Charsets.UTF_8),
            )
            assertFalse(wrongProfile.body.toString(Charsets.UTF_8).contains("portal.invalid"))
        }
    }

    @Test
    fun `an oversized body is refused before sending and by the server`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            val client = client(server)
            val huge = buildJsonObject { put("blob", "x".repeat(PORTAL_RESTORE_MAX_BODY_BYTES)) }

            assertEquals(PortalRestoreError.PayloadTooLarge, client.create(1, huge).failure())
            assertTrue(fixtures.requests.isEmpty())

            val transport = OkHttpPortalRestoreTransport(http())
            val url = server.url(PORTAL_RESTORE_PATH + "?profile_id=1").toString()
            val body = bodyText(huge).toByteArray()
            assertTrue(body.size > PORTAL_RESTORE_MAX_BODY_BYTES)
            val response = transport.execute(
                PortalRestoreRequest(
                    "PUT",
                    url,
                    authHeaders() + mapOf("Content-Type" to "application/json", "If-None-Match" to "*"),
                    body,
                ),
            )
            assertEquals(413, response.code)
            assertEquals("""{"error":"payload_too_large"}""", response.body.toString(Charsets.UTF_8))
        }
    }

    @Test
    fun `an oversized response is rejected without buffering it whole`() = runTest {
        MockWebServer().use { server ->
            val client = client(server)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "\"v1\"")
                    .setBody("{\"schema_version\":1,\"config\":{\"blob\":\"" + "x".repeat(PORTAL_RESTORE_MAX_BODY_BYTES) + "\"}}"),
            )
            assertEquals(PortalRestoreError.PayloadTooLarge, client.load(1).failure())
        }
    }

    @Test
    fun `401 refreshes the bearer once and retries`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            var token = "expired-token"
            val client = client(
                server = server,
                token = { token },
                refresh = {
                    token = "fixture-bearer"
                    true
                },
            )

            assertNull(client.load(3).success())
            assertEquals(2, fixtures.requests.size)
            assertEquals("Bearer expired-token", fixtures.requests[0].header("Authorization"))
            assertEquals("Bearer fixture-bearer", fixtures.requests[1].header("Authorization"))
        }
    }

    @Test
    fun `401 without a successful refresh fails unauthorized`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            val client = client(server, token = { "expired-token" }, refresh = { false })

            assertEquals(PortalRestoreError.Unauthorized, client.load(1).failure())
            assertEquals(1, fixtures.requests.size)
        }
    }

    @Test
    fun `a missing or malformed bearer never reaches the network`() = runTest {
        MockWebServer().use { server ->
            val fixtures = PortalRestoreFixtureServer()
            server.dispatcher = fixtures
            assertEquals(PortalRestoreError.Unauthorized, client(server, token = { null }).load(1).failure())
            assertEquals(
                PortalRestoreError.Unauthorized,
                client(server, token = { "bad\r\nX-Injected: yes" }).load(1).failure(),
            )
            assertTrue(fixtures.requests.isEmpty())
        }
    }

    @Test
    fun `invalid responses are rejected`() = runTest {
        MockWebServer().use { server ->
            val client = client(server)
            val document = resourceText("document-portal.json")

            server.enqueue(MockResponse().setResponseCode(200).setBody(document))
            assertEquals(PortalRestoreError.InvalidResponse, client.load(1).failure())

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "W/\"v1\"")
                    .setBody(document),
            )
            assertEquals(PortalRestoreError.InvalidResponse, client.load(1).failure())

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("ETag", "\"v1\"")
                    .setBody("{\"schema_version\":2,\"config\":{}}"),
            )
            assertEquals(PortalRestoreError.InvalidResponse, client.load(1).failure())
        }
    }

    @Test
    fun `transport failures and server errors map to stable errors`() = runTest {
        MockWebServer().use { server ->
            val client = client(server)

            server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"server_error"}"""))
            assertEquals(PortalRestoreError.ServerError(500), client.load(1).failure())

            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"rate_limited"}"""))
            assertEquals(PortalRestoreError.RateLimited, client.load(1).failure())
        }

        val closed = MockWebServer().apply { start() }
        val port = closed.port
        closed.shutdown()
        val dead = PortalRestoreClient(
            baseUrl = "http://127.0.0.1:$port",
            apikey = "fixture-apikey",
            bearerProvider = { "fixture-bearer" },
            transport = OkHttpPortalRestoreTransport(http()),
        )
        assertEquals(PortalRestoreError.TransportFailure, dead.load(1).failure())
    }

    @Test
    fun `https is required outside loopback`() {
        val transport = PortalRestoreTransport { error("unused") }
        assertThrows(IllegalArgumentException::class.java) {
            PortalRestoreClient("http://api.example.com", "fixture-apikey", { null }, transport = transport)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PortalRestoreClient("https://user:pass@api.example.com", "fixture-apikey", { null }, transport = transport)
        }
        PortalRestoreClient("https://api.example.com/", "fixture-apikey", { null }, transport = transport)
        PortalRestoreClient("http://127.0.0.1:54321", "fixture-apikey", { null }, transport = transport)
    }

    @Test
    fun `request and snapshot text never expose the bearer or config`() {
        val body = config("document-portal.json")
        val document = PortalRestoreDocument(PORTAL_RESTORE_SCHEMA_VERSION, body)
        val request = PortalRestoreRequest(
            "PUT",
            "https://api.example.com/functions/v1/iptv-config?profile_id=1",
            mapOf("Authorization" to "Bearer secret-token", "apikey" to "secret-key"),
            byteArrayOf(1, 2, 3),
        )
        val snapshot = PortalRestoreSnapshot(document, "\"v1\"")
        val conflict = PortalRestoreError.Conflict(snapshot)

        for (text in listOf(document.toString(), request.toString(), snapshot.toString(), conflict.toString())) {
            assertFalse(text.contains("secret-token"))
            assertFalse(text.contains("secret-key"))
            assertFalse(text.contains("portal.invalid"))
            assertFalse(text.contains("02:00:00:00:00:01"))
        }
    }

    private fun client(
        server: MockWebServer,
        token: () -> String? = { "fixture-bearer" },
        refresh: () -> Boolean = { false },
    ) = PortalRestoreClient(
        baseUrl = server.url("/").toString(),
        apikey = "fixture-apikey",
        bearerProvider = { token() },
        refreshBearer = { refresh() },
        transport = OkHttpPortalRestoreTransport(http()),
    )

    private fun http() = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun authHeaders() = mapOf(
        "Authorization" to "Bearer fixture-bearer",
        "apikey" to "fixture-apikey",
    )

    private fun config(name: String): JsonObject =
        (Json.parseToJsonElement(resourceText(name)) as JsonObject)["config"] as JsonObject

    private fun bodyText(config: JsonObject): String =
        Json.encodeToString(
            PortalRestoreDocument.serializer(),
            PortalRestoreDocument(PORTAL_RESTORE_SCHEMA_VERSION, config),
        )

    private fun resourceText(name: String): String =
        requireNotNull(javaClass.getResource("/portal-restore/$name")) { "Missing fixture $name" }
            .readText(Charsets.UTF_8)

    private fun <T> PortalRestoreResult<T>.success(): T = when (this) {
        is PortalRestoreResult.Success -> value
        is PortalRestoreResult.Failure -> throw AssertionError("Expected success, got $error")
    }

    private fun <T> PortalRestoreResult<T>.failure(): PortalRestoreError = when (this) {
        is PortalRestoreResult.Success -> throw AssertionError("Expected failure, got success")
        is PortalRestoreResult.Failure -> error
    }
}
