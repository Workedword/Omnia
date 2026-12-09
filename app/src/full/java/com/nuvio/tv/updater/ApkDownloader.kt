package com.nuvio.tv.updater

import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

private const val HTTP_PARTIAL_CONTENT = 206
private const val HTTP_RANGE_NOT_SATISFIABLE = 416
private const val HASH_BUFFER_SIZE = 64 * 1024

/** Identifies which release a partial file holds, so a later attempt never appends to another one's bytes. */
private data class PartialDownload(
    val urlFingerprint: String,
    /** Strong validator of the bytes on disk, sent back as If-Range. */
    val etag: String?
)

/**
 * Downloads release APKs.
 *
 * A dropped connection no longer throws the transfer away: the part on disk is kept and the next attempt asks the
 * host for the rest with a `Range` request, so one 140 MB update costs a retry instead of a re-download. A host that
 * ignores `Range` answers 200 with the whole file and is handled by starting over. Either way the finished file is
 * checked against the release's SHA-256 before it is handed on.
 */
@Singleton
class ApkDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    suspend fun download(
        url: String,
        destinationFile: File,
        expectedSha256: String? = null,
        mirror: OutputStream? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit
    ): Result<File> {
        return runCatching {
            destinationFile.parentFile?.mkdirs()
            try {
                downloadOnce(url, destinationFile, expectedSha256, onProgress, mirror)
            } catch (_: RangeNotSatisfiable) {
                // The part on disk no longer fits the file (it changed, or the part already covers it). Start once
                // from zero instead of appending bytes that belong to a different transfer.
                destinationFile.delete()
                partialFile(destinationFile).delete()
                downloadOnce(url, destinationFile, expectedSha256, onProgress, mirror)
            }
        }
    }

    private fun downloadOnce(
        url: String,
        destinationFile: File,
        expectedSha256: String?,
        onProgress: (Long, Long?) -> Unit,
        mirror: OutputStream?
    ): File {
        val fingerprint = fingerprint(url)
        var partial = readPartial(destinationFile)
        if (partial != null && partial.urlFingerprint != fingerprint) {
            // The partial belongs to a different release (the asset name was reused); its bytes cannot be continued.
            destinationFile.delete()
            partial = null
        }
        val resumeFrom = if (partial == null) 0L else destinationFile.length().coerceAtLeast(0L)
        if (resumeFrom == 0L) partialFile(destinationFile).delete()

        val request = downloadRequest(url).newBuilder()
            .apply {
                if (resumeFrom > 0) {
                    header("Range", "bytes=$resumeFrom-")
                    partial?.etag?.let { header("If-Range", it) }
                }
            }
            .build()

        val digest = MessageDigest.getInstance("SHA-256")
        okHttpClient.newCall(request).execute().use { response ->
            if (response.code == HTTP_RANGE_NOT_SATISFIABLE && resumeFrom > 0) throw RangeNotSatisfiable()
            if (!response.isSuccessful) error("Download failed: HTTP ${response.code}")
            val body = response.body ?: error("Empty download body")
            // 206 means the host honoured Range and the body continues what is on disk; 200 means it sent the whole
            // file and the partial has to be discarded.
            val appending = resumeFrom > 0 && response.code == HTTP_PARTIAL_CONTENT
            val alreadyOnDisk = if (appending) resumeFrom else 0L
            if (appending) digest.updateFrom(destinationFile)
            val total = if (appending) {
                totalFromContentRange(response.header("Content-Range"))
                    ?: (alreadyOnDisk + body.contentLength()).takeIf { it > 0 }
            } else {
                body.contentLength().takeIf { it > 0 }
            }
            // Remember which bytes the partial holds before writing them, so a later attempt can prove they still
            // belong to this URL and file.
            savePartial(destinationFile, PartialDownload(fingerprint, strongEtag(response.header("ETag"))))

            FileOutputStream(destinationFile, appending).use { output ->
                body.byteStream().use { input ->
                    transfer(input, output, digest, total, alreadyOnDisk, onProgress, mirror)
                }
            }
        }

        if (!Checksum.matches(expectedSha256, Checksum.toHex(digest.digest()))) {
            destinationFile.delete()
            partialFile(destinationFile).delete()
            error("The downloaded update didn't pass its safety check, so it was not installed. Please try again.")
        }
        partialFile(destinationFile).delete()
        return destinationFile
    }

    private fun downloadRequest(url: String): Request = Request.Builder()
        .url(url)
        // Range offsets count the bytes on the wire, so the transfer must not be transparently decompressed.
        .header("Accept-Encoding", "identity")
        // A large update has nothing useful to do in the shared HTTP cache: it is too big to be stored, and a cached
        // body would only add a second write of the same bytes.
        .cacheControl(CacheControl.Builder().noStore().build())
        .build()

    private fun transfer(
        input: InputStream,
        output: OutputStream,
        digest: MessageDigest,
        total: Long?,
        alreadyOnDisk: Long,
        onProgress: (Long, Long?) -> Unit,
        mirror: OutputStream?
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var downloaded = alreadyOnDisk
        // Progress is passed on a few times a second, not per chunk: redrawing the banner thousands of times
        // starved the app on slower boxes.
        var lastReportAt = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            // A caller that installs while downloading receives the same bytes here; nothing is read back later.
            mirror?.write(buffer, 0, read)
            digest.update(buffer, 0, read)
            downloaded += read
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastReportAt >= 250L) {
                lastReportAt = now
                onProgress(downloaded, total)
            }
        }
        onProgress(downloaded, total)
        output.flush()
        mirror?.flush()
    }

    private fun MessageDigest.updateFrom(file: File) {
        file.inputStream().use { input ->
            val buffer = ByteArray(HASH_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                update(buffer, 0, read)
            }
        }
    }

    /**
     * The host says how large the whole file is in `Content-Range: bytes start-end/total`; that total, not the
     * remaining body length, is what the progress bar has to divide by.
     */
    internal fun totalFromContentRange(value: String?): Long? =
        value?.substringAfter('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0 }

    private fun fingerprint(url: String): String =
        Checksum.toHex(MessageDigest.getInstance("SHA-256").digest(url.toByteArray()))

    private fun strongEtag(etag: String?): String? =
        etag?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/") }

    private fun partialFile(destinationFile: File): File =
        File(destinationFile.parentFile, destinationFile.name + ".partial")

    private fun readPartial(destinationFile: File): PartialDownload? = runCatching {
        val lines = partialFile(destinationFile).readLines()
        PartialDownload(lines.first(), lines.getOrNull(1)?.takeIf { it.isNotBlank() })
    }.getOrNull()

    private fun savePartial(destinationFile: File, partial: PartialDownload) {
        runCatching {
            partialFile(destinationFile).writeText(partial.urlFingerprint + "\n" + (partial.etag ?: ""))
        }
    }

    private class RangeNotSatisfiable : Exception()
}
