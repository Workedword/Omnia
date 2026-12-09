package com.nuvio.tv.data.addonimport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Fetches the one thing the existing add-on API cannot: the collection document the user linked.
 * It uses the same permissive client the add-on API itself uses (addonPermissive), so a self-hosted
 * collection on a self-signed certificate behaves like its manifests already do. Manifests are
 * fetched through AddonRepository.fetchAddon, not here.
 */
@Singleton
class AddonImportFetcher @Inject constructor(
    @Named("addonPermissive") private val client: OkHttpClient
) {

    suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Collection request failed (HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("Collection response was empty")
            if (body.contentLength() > MAX_BYTES) {
                throw IOException("Collection is too large to import")
            }
            val text = body.string()
            if (text.length > MAX_BYTES) {
                throw IOException("Collection is too large to import")
            }
            text
        }
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
