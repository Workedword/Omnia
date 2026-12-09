package com.nuvio.tv.updater

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The update host (GitHub Releases) serves Range requests with 206, verified against a real asset on 2026-12-05.
 * These tests keep the client half honest: a dropped transfer continues instead of restarting, and a host that
 * ignores Range is not appended to.
 */
class ApkDownloaderResumeTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: ApkDownloader

    private val payload = ByteArray(300_000) { index -> (index % 251).toByte() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = ApkDownloader(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `continues a partial download with a range request`() = runBlocking {
        server.dispatcher = rangeAwareDispatcher()
        val target = File(temporaryFolder.root, "update.apk")

        val first = downloader.download(url(), target, sha256(payload)) { _, _ -> }
        assertTrue("the first attempt should fail mid-body", first.isFailure)
        val partial = target.length()
        assertTrue("expected a partial file, got $partial bytes", partial in 1 until payload.size.toLong())

        val second = downloader.download(url(), target, sha256(payload)) { _, _ -> }
        assertTrue(second.exceptionOrNull()?.message, second.isSuccess)
        assertArrayEquals(payload, target.readBytes())

        val firstRequest = server.takeRequest()
        val secondRequest = server.takeRequest()
        assertNull(firstRequest.headers["Range"])
        assertEquals("bytes=$partial-", secondRequest.headers["Range"])
        // The resume bookkeeping is gone once the file is complete.
        assertFalse(File(target.parentFile, target.name + ".partial").exists())
    }

    @Test
    fun `restarts instead of appending when the host ignores the range`() = runBlocking {
        var requests = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests++
                return if (requests == 1) {
                    // Claims the whole file and then drops the connection halfway through it.
                    MockResponse()
                        .setResponseCode(200)
                        .setBody(Buffer().write(payload))
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                } else {
                    // Ignores Range without saying so: a full 200 body over a partial file.
                    MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
                }
            }
        }
        val target = File(temporaryFolder.root, "update.apk")

        assertTrue(downloader.download(url(), target, sha256(payload)) { _, _ -> }.isFailure)
        assertTrue("the partial file should still be there", target.length() > 0)

        val resumed = downloader.download(url(), target, sha256(payload)) { _, _ -> }
        assertTrue(resumed.exceptionOrNull()?.message, resumed.isSuccess)
        assertArrayEquals(payload, target.readBytes())

        server.takeRequest()
        val secondRequest = server.takeRequest()
        assertTrue("the retry should still ask for the rest first", secondRequest.headers["Range"]!!.startsWith("bytes="))
    }

    @Test
    fun `drops a download that does not match the release checksum`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        val target = File(temporaryFolder.root, "update.apk")

        val result = downloader.download(url(), target, "0".repeat(64)) { _, _ -> }

        assertTrue(result.isFailure)
        assertFalse("a bad file must not stay on disk", target.exists())
    }

    @Test
    fun `mirrors the bytes of a whole download into the installer stream`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        val target = File(temporaryFolder.root, "update.apk")
        val mirror = ByteArrayOutputStream()

        val result = downloader.download(url(), target, sha256(payload), mirror = mirror) { _, _ -> }

        assertTrue(result.exceptionOrNull()?.message, result.isSuccess)
        // The session received the whole APK, so the install does not have to read the file back.
        assertEquals(payload.size.toLong(), mirror.size().toLong())
        assertArrayEquals(payload, mirror.toByteArray())
        assertArrayEquals(payload, target.readBytes())
    }

    @Test
    fun `resumed bytes alone do not fill the installer stream`() = runBlocking {
        server.dispatcher = rangeAwareDispatcher()
        val target = File(temporaryFolder.root, "update.apk")

        assertTrue(downloader.download(url(), target, sha256(payload)) { _, _ -> }.isFailure)
        val partial = target.length()
        val mirror = ByteArrayOutputStream()

        val resumed = downloader.download(url(), target, sha256(payload), mirror = mirror) { _, _ -> }

        assertTrue(resumed.exceptionOrNull()?.message, resumed.isSuccess)
        // Only the rest arrived, so the caller must install the file rather than commit the session.
        assertEquals(payload.size - partial, mirror.size().toLong())
        assertArrayEquals(payload, target.readBytes())
    }

    @Test
    fun `reads the whole-file size from Content-Range`() {
        assertEquals(1000L, downloader.totalFromContentRange("bytes 10-19/1000"))
        assertNull(downloader.totalFromContentRange("bytes 10-19/*"))
        assertNull(downloader.totalFromContentRange(null))
    }

    private fun rangeAwareDispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val range = request.headers["Range"]
            return if (range == null) {
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(payload))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            } else {
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                    .setBody(Buffer().write(payload, start, payload.size - start))
            }
        }
    }

    private fun url(): String = server.url("/releases/update.apk").toString()

    private fun sha256(bytes: ByteArray): String =
        Checksum.toHex(MessageDigest.getInstance("SHA-256").digest(bytes))
}
