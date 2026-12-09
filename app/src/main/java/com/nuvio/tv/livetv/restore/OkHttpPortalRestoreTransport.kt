package com.nuvio.tv.livetv.restore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer

/**
 * OkHttp transport for [PortalRestoreClient]. The injected client must not follow redirects or
 * cache, so a bearer is never replayed to another origin and no document is written to an HTTP
 * cache. This class adds no logging and reads at most one byte past the cap, so an oversized
 * response is detected without buffering it whole.
 */
internal class OkHttpPortalRestoreTransport(
    private val client: OkHttpClient,
    private val maxBodyBytes: Int = PORTAL_RESTORE_MAX_BODY_BYTES,
) : PortalRestoreTransport {
    init {
        require(maxBodyBytes in 1..PORTAL_RESTORE_MAX_BODY_BYTES) {
            "The portal restore body cap is invalid."
        }
        require(!client.followRedirects && !client.followSslRedirects) {
            "The portal restore client must not follow redirects."
        }
        require(client.cache == null) {
            "The portal restore client must not cache."
        }
    }

    override suspend fun execute(request: PortalRestoreRequest): PortalRestoreResponse =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(request.url)
            request.headers.forEach { (name, value) -> builder.header(name, value) }
            val body = request.body?.toRequestBody(JSON)
            val call = client.newCall(builder.method(request.method, body).build())
            call.execute().use { response ->
                val bytes = readBounded(response.body?.source())
                PortalRestoreResponse(
                    code = response.code,
                    headers = response.headers.toMap(),
                    body = bytes,
                )
            }
        }

    /** Reads at most [maxBodyBytes] + 1 bytes so the caller can distinguish "too large". */
    private fun readBounded(source: okio.BufferedSource?): ByteArray {
        if (source == null) return ByteArray(0)
        val limit = maxBodyBytes.toLong() + 1L
        val buffer = Buffer()
        var total = 0L
        while (total < limit) {
            val read = source.read(buffer, minOf(8_192L, limit - total))
            if (read == -1L) break
            total += read
        }
        return buffer.readByteArray()
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
