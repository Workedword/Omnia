package com.nuvio.tv.livetv.restore

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.URI

internal const val PORTAL_RESTORE_SCHEMA_VERSION = 1
internal const val PORTAL_RESTORE_MAX_BODY_BYTES = 262_144
internal const val PORTAL_RESTORE_PATH = "/functions/v1/iptv-config"

/**
 * One saved profile document. [config] is opaque to this layer and belongs to the Live TV
 * setup; it must never be logged.
 */
@Serializable
internal data class PortalRestoreDocument(
    val schema_version: Int = PORTAL_RESTORE_SCHEMA_VERSION,
    val config: JsonObject,
) {
    override fun toString() = "PortalRestoreDocument(schema_version=$schema_version, config=<redacted>)"
}

internal data class PortalRestoreSnapshot(
    val document: PortalRestoreDocument,
    val etag: String,
) {
    override fun toString() = "PortalRestoreSnapshot(etag=<redacted>)"
}

internal sealed class PortalRestoreError(message: String? = null) : Exception(message) {
    object InvalidRequest : PortalRestoreError()
    object Unauthorized : PortalRestoreError()
    object NotFound : PortalRestoreError()
    object PreconditionFailed : PortalRestoreError()
    object PreconditionRequired : PortalRestoreError()
    object PayloadTooLarge : PortalRestoreError()
    object UnsupportedMediaType : PortalRestoreError()
    object RateLimited : PortalRestoreError()
    object InvalidResponse : PortalRestoreError()
    object TransportFailure : PortalRestoreError()
    data class ServerError(val status: Int) : PortalRestoreError()
    data class Conflict(val current: PortalRestoreSnapshot?) : PortalRestoreError() {
        override fun toString() = "Conflict(current=${if (current == null) "none" else "<redacted>"})"
    }
}

internal sealed interface PortalRestoreResult<out T> {
    data class Success<T>(val value: T) : PortalRestoreResult<T>
    data class Failure(val error: PortalRestoreError) : PortalRestoreResult<Nothing>
}

internal data class PortalRestoreRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray?,
) {
    override fun toString() = "PortalRestoreRequest(method=$method, url=$url, headers=<redacted>, body=${body?.size ?: 0} bytes)"
}

internal data class PortalRestoreResponse(
    val code: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    override fun toString() = "PortalRestoreResponse(code=$code, headers=<redacted>, body=${body.size} bytes)"
}

/** The HTTP seam; tests supply a synthetic contract server, production supplies OkHttp. */
internal fun interface PortalRestoreTransport {
    suspend fun execute(request: PortalRestoreRequest): PortalRestoreResponse
}

/**
 * Client for the staging portal-restore contract. It owns the HTTP shape, conditional headers,
 * ETag handling and error mapping only; account and profile ownership stay server-side.
 *
 * Nothing here logs or persists the bearer, the gateway key, the document or its ETag. The
 * production wiring supplies the bearer from the existing account session and the gateway key
 * from the configured backend.
 */
internal class PortalRestoreClient(
    baseUrl: String,
    apikey: String,
    private val bearerProvider: suspend () -> String?,
    private val refreshBearer: suspend () -> Boolean = { false },
    private val transport: PortalRestoreTransport,
    private val json: Json = Json { encodeDefaults = true },
    private val maxBodyBytes: Int = PORTAL_RESTORE_MAX_BODY_BYTES,
) {
    private val root: String = normalizeBaseUrl(baseUrl)
    private val gatewayKey: String = visibleSecret(apikey)
        ?: throw IllegalArgumentException("The portal restore gateway key is invalid.")

    init {
        require(maxBodyBytes in 1..PORTAL_RESTORE_MAX_BODY_BYTES) {
            "The portal restore body cap is invalid."
        }
    }

    /** GET. A 404 means absent or inaccessible; the contract makes those indistinguishable. */
    suspend fun load(profileId: Int): PortalRestoreResult<PortalRestoreSnapshot?> {
        val response = when (val sent = send(profileId, "GET", null, emptyMap())) {
            is PortalRestoreResult.Success -> sent.value
            is PortalRestoreResult.Failure -> return sent
        }
        return when (response.code) {
            200 -> parseSnapshot(response)
            404 -> PortalRestoreResult.Success(null)
            else -> PortalRestoreResult.Failure(mapError(response.code))
        }
    }

    /** Create with `If-None-Match: *`. A duplicate creation becomes [PortalRestoreError.Conflict]. */
    suspend fun create(profileId: Int, config: JsonObject): PortalRestoreResult<PortalRestoreSnapshot> {
        val body = encode(config) ?: return PortalRestoreResult.Failure(PortalRestoreError.PayloadTooLarge)
        val response = when (val sent = send(
            profileId,
            "PUT",
            body,
            mapOf("Content-Type" to "application/json", "If-None-Match" to "*"),
        )) {
            is PortalRestoreResult.Success -> sent.value
            is PortalRestoreResult.Failure -> return sent
        }
        return when (response.code) {
            201 -> parseSnapshot(response)
            412 -> conflict(profileId)
            else -> PortalRestoreResult.Failure(mapError(response.code))
        }
    }

    /** Replace the exact version in [etag] with `If-Match`. */
    suspend fun replace(
        profileId: Int,
        config: JsonObject,
        etag: String,
    ): PortalRestoreResult<PortalRestoreSnapshot> {
        val match = strongEtag(etag)
            ?: return PortalRestoreResult.Failure(PortalRestoreError.PreconditionRequired)
        val body = encode(config) ?: return PortalRestoreResult.Failure(PortalRestoreError.PayloadTooLarge)
        val response = when (val sent = send(
            profileId,
            "PUT",
            body,
            mapOf("Content-Type" to "application/json", "If-Match" to match),
        )) {
            is PortalRestoreResult.Success -> sent.value
            is PortalRestoreResult.Failure -> return sent
        }
        return when (response.code) {
            200 -> parseSnapshot(response)
            412 -> conflict(profileId)
            else -> PortalRestoreResult.Failure(mapError(response.code))
        }
    }

    /** Delete the exact version in [etag] with `If-Match`. */
    suspend fun delete(profileId: Int, etag: String): PortalRestoreResult<Unit> {
        val match = strongEtag(etag)
            ?: return PortalRestoreResult.Failure(PortalRestoreError.PreconditionRequired)
        val response = when (val sent = send(profileId, "DELETE", null, mapOf("If-Match" to match))) {
            is PortalRestoreResult.Success -> sent.value
            is PortalRestoreResult.Failure -> return sent
        }
        return when (response.code) {
            204 -> PortalRestoreResult.Success(Unit)
            412 -> conflict(profileId)
            else -> PortalRestoreResult.Failure(mapError(response.code))
        }
    }

    /** Create when [etag] is null, replace otherwise. */
    suspend fun save(
        profileId: Int,
        config: JsonObject,
        etag: String?,
    ): PortalRestoreResult<PortalRestoreSnapshot> =
        if (etag == null) create(profileId, config) else replace(profileId, config, etag)

    private suspend fun send(
        profileId: Int,
        method: String,
        body: ByteArray?,
        extraHeaders: Map<String, String>,
    ): PortalRestoreResult<PortalRestoreResponse> {
        require(profileId >= 0) { "The profile id is invalid." }
        var refreshed = false
        while (true) {
            val token = visibleSecret(bearerProvider())
                ?: return PortalRestoreResult.Failure(PortalRestoreError.Unauthorized)
            val headers = linkedMapOf(
                "Accept" to "application/json",
                "Cache-Control" to "no-store",
                "apikey" to gatewayKey,
                "Authorization" to "Bearer $token",
            )
            headers.putAll(extraHeaders)
            val response = try {
                transport.execute(PortalRestoreRequest(method, url(profileId), headers, body))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return PortalRestoreResult.Failure(PortalRestoreError.TransportFailure)
            }
            if (response.code == 401 && !refreshed) {
                refreshed = true
                val refreshedNow = try {
                    refreshBearer()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (refreshedNow) continue
            }
            return PortalRestoreResult.Success(response)
        }
    }

    private fun url(profileId: Int): String = "$root$PORTAL_RESTORE_PATH?profile_id=$profileId"

    private fun encode(config: JsonObject): ByteArray? {
        val document = PortalRestoreDocument(PORTAL_RESTORE_SCHEMA_VERSION, config)
        val text = json.encodeToString(PortalRestoreDocument.serializer(), document)
        return text.toByteArray(Charsets.UTF_8).takeIf { it.size <= maxBodyBytes }
    }

    private fun parseSnapshot(response: PortalRestoreResponse): PortalRestoreResult<PortalRestoreSnapshot> {
        if (response.body.size > maxBodyBytes) {
            return PortalRestoreResult.Failure(PortalRestoreError.PayloadTooLarge)
        }
        val etag = strongEtag(response.header("ETag"))
            ?: return PortalRestoreResult.Failure(PortalRestoreError.InvalidResponse)
        val document = try {
            json.decodeFromString(PortalRestoreDocument.serializer(), response.body.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            return PortalRestoreResult.Failure(PortalRestoreError.InvalidResponse)
        }
        if (document.schema_version != PORTAL_RESTORE_SCHEMA_VERSION) {
            return PortalRestoreResult.Failure(PortalRestoreError.InvalidResponse)
        }
        return PortalRestoreResult.Success(PortalRestoreSnapshot(document, etag))
    }

    private suspend fun conflict(profileId: Int): PortalRestoreResult<Nothing> {
        val fresh = when (val loaded = load(profileId)) {
            is PortalRestoreResult.Success -> loaded.value
            is PortalRestoreResult.Failure -> null
        }
        return PortalRestoreResult.Failure(PortalRestoreError.Conflict(fresh))
    }

    private fun mapError(status: Int): PortalRestoreError = when (status) {
        400 -> PortalRestoreError.InvalidRequest
        401 -> PortalRestoreError.Unauthorized
        404 -> PortalRestoreError.NotFound
        412 -> PortalRestoreError.PreconditionFailed
        413 -> PortalRestoreError.PayloadTooLarge
        415 -> PortalRestoreError.UnsupportedMediaType
        428 -> PortalRestoreError.PreconditionRequired
        429 -> PortalRestoreError.RateLimited
        in 500..599 -> PortalRestoreError.ServerError(status)
        else -> PortalRestoreError.InvalidResponse
    }

    private fun PortalRestoreResponse.header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun strongEtag(value: String?): String? {
        val trimmed = value?.trim() ?: return null
        if (trimmed.length !in 3..256) return null
        if (!trimmed.startsWith('"') || !trimmed.endsWith('"')) return null
        val inner = trimmed.substring(1, trimmed.length - 1)
        if (inner.isEmpty()) return null
        // A strong ETag is a quoted opaque tag: visible ASCII only, no embedded DQUOTE.
        if (inner.any { it < '\u0021' || it > '\u007E' || it == '"' }) return null
        return trimmed
    }

    private fun visibleSecret(value: String?): String? {
        val trimmed = value?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > 16 * 1024) return null
        if (trimmed.any { it < '\u0021' || it > '\u007E' }) return null
        return trimmed
    }

    private fun normalizeBaseUrl(value: String): String {
        val uri = try {
            URI(value.trim())
        } catch (_: Exception) {
            throw IllegalArgumentException("The portal restore endpoint is invalid.")
        }
        val https = uri.scheme.equals("https", ignoreCase = true)
        val loopback = uri.host in LOOPBACK_HOSTS
        require(https || (uri.scheme.equals("http", ignoreCase = true) && loopback)) {
            "The portal restore endpoint must use HTTPS."
        }
        require(
            !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null,
        ) {
            "The portal restore endpoint is invalid."
        }
        return value.trim().trimEnd('/')
    }

    private companion object {
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1")
    }
}
