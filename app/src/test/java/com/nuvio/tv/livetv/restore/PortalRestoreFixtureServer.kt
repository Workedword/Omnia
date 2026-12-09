package com.nuvio.tv.livetv.restore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest

/**
 * A synthetic implementation of the staging portal-restore contract, used by the client tests.
 * It is deliberately strict: the success path, conflicts, missing conditions, oversized bodies,
 * wrong profiles and deleted documents all behave the way the written contract says, so the
 * client is tested against the interface rather than the eventual server implementation.
 *
 * It stores its own synthetic documents in memory only and never touches the network.
 */
internal class PortalRestoreFixtureServer(
    private val bearer: String = "fixture-bearer",
    private val apikey: String = "fixture-apikey",
    private val ownedProfiles: Set<Int> = setOf(1, 3),
) : Dispatcher() {
    internal data class Seen(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        fun bodyText(): String = body.toString(Charsets.UTF_8)
    }

    private data class Stored(val body: String, val etag: String)

    private val json = Json
    private val documents = mutableMapOf<Int, Stored>()
    private val seen = mutableListOf<Seen>()
    private var version = 0L

    val requests: List<Seen>
        @Synchronized get() = seen.toList()

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body.readByteArray()
        val method = request.method.orEmpty()
        val path = request.path.orEmpty()
        seen += Seen(method, path, request.headers.toMap(), body)

        if (request.getHeader("Authorization") != "Bearer $bearer" ||
            request.getHeader("apikey") != apikey
        ) {
            return error(401, "error-401-unauthorized.json")
        }
        if (path.substringBefore('?') != PORTAL_RESTORE_PATH) {
            return error(404, "error-404-not-found.json")
        }
        val profile = profileId(path)
        if (profile == null || profile !in ownedProfiles) {
            return error(404, "error-404-not-found.json")
        }
        return when (method) {
            "GET" -> get(profile)
            "PUT" -> put(request, profile, body)
            "DELETE" -> delete(request, profile)
            else -> error(400, "error-400-invalid-request.json")
        }
    }

    private fun get(profile: Int): MockResponse {
        val stored = documents[profile] ?: return error(404, "error-404-not-found.json")
        return MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setHeader("Cache-Control", "no-store")
            .setHeader("ETag", stored.etag)
            .setBody(stored.body)
    }

    private fun put(request: RecordedRequest, profile: Int, body: ByteArray): MockResponse {
        if (request.getHeader("Content-Type").orEmpty().substringBefore(';').trim()
                .lowercase() != "application/json"
        ) {
            return error(415, "error-415-unsupported-media-type.json")
        }
        if (body.size > PORTAL_RESTORE_MAX_BODY_BYTES) {
            return error(413, "error-413-payload-too-large.json")
        }
        val noneMatch = request.getHeader("If-None-Match")
        val match = request.getHeader("If-Match")
        if (noneMatch != null && match != null) {
            return error(400, "error-400-invalid-request.json")
        }
        if (noneMatch == null && match == null) {
            return error(428, "error-428-precondition-required.json")
        }
        if (noneMatch != null && noneMatch != "*") {
            return error(400, "error-400-invalid-request.json")
        }
        val document = validDocument(body.toString(Charsets.UTF_8))
            ?: return error(400, "error-400-invalid-request.json")
        if (noneMatch == "*") {
            if (documents.containsKey(profile)) {
                return error(412, "error-412-precondition-failed.json")
            }
            val fresh = Stored(document, nextEtag())
            documents[profile] = fresh
            return writable(201, fresh)
        }
        val current = documents[profile] ?: return error(412, "error-412-precondition-failed.json")
        if (match != current.etag) {
            return error(412, "error-412-precondition-failed.json")
        }
        val fresh = Stored(document, nextEtag())
        documents[profile] = fresh
        return writable(200, fresh)
    }

    private fun delete(request: RecordedRequest, profile: Int): MockResponse {
        if (request.getHeader("If-None-Match") != null) {
            return error(400, "error-400-invalid-request.json")
        }
        val match = request.getHeader("If-Match")
            ?: return error(428, "error-428-precondition-required.json")
        val current = documents[profile] ?: return error(412, "error-412-precondition-failed.json")
        if (match != current.etag) {
            return error(412, "error-412-precondition-failed.json")
        }
        documents.remove(profile)
        return MockResponse().setResponseCode(204).setHeader("Cache-Control", "no-store")
    }

    private fun writable(status: Int, stored: Stored): MockResponse = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setHeader("Cache-Control", "no-store")
        .setHeader("ETag", stored.etag)
        .setBody(stored.body)

    /** Returns the canonical document text when it is schema 1 with an object config. */
    private fun validDocument(text: String): String? {
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val schema = (obj["schema_version"] as? JsonPrimitive)?.intOrNull ?: return null
        if (schema != PORTAL_RESTORE_SCHEMA_VERSION) return null
        if (obj["config"] !is JsonObject) return null
        return text
    }

    private fun nextEtag(): String {
        version += 1
        return "\"v$version\""
    }

    private fun profileId(path: String): Int? {
        val params = path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        val values = params.filter { it.substringBefore('=') == "profile_id" }
        if (values.size != 1) return null
        return values.single().substringAfter('=', "").toIntOrNull()
    }

    private fun error(status: Int, fixture: String): MockResponse = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setHeader("Cache-Control", "no-store")
        .setBody(fixtures.getValue(fixture))

    private companion object {
        val fixtures: Map<String, String> = listOf(
            "error-400-invalid-request.json",
            "error-401-unauthorized.json",
            "error-404-not-found.json",
            "error-412-precondition-failed.json",
            "error-413-payload-too-large.json",
            "error-415-unsupported-media-type.json",
            "error-428-precondition-required.json",
        ).associateWith { name ->
            PortalRestoreFixtureServer::class.java.getResource("/portal-restore/$name")?.readText(Charsets.UTF_8)?.trim()
                ?: error("Missing portal restore fixture $name")
        }
    }
}
