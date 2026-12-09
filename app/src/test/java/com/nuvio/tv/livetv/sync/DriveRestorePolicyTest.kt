package com.nuvio.tv.livetv.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fresh-install Drive restore is add-only: it may add sources and settings, never replace
 * or remove what this TV already has. These tests pin that policy down without Android or Drive.
 */
class DriveRestorePolicyTest {

    @Test
    fun `an empty setup takes every source from the drive copy`() {
        val remote = payload(
            "playlists" to playlists(source("a"), source("b")),
        )

        val target = DriveRestorePolicy.target(JSONObject(), remote)

        assertEquals(listOf("a", "b"), ids(target))
        assertTrue(DriveRestorePolicy.changesAnything(JSONObject(), remote))
    }

    @Test
    fun `the fresh-install offer is gated on availability and shown once`() {
        assertFalse(DriveRestorePolicy.shouldOffer(available = false, dismissed = false))
        assertTrue(DriveRestorePolicy.shouldOffer(available = true, dismissed = false))
        assertFalse(DriveRestorePolicy.shouldOffer(available = true, dismissed = true))
        assertFalse(DriveRestorePolicy.shouldOffer(available = false, dismissed = true))
    }

    @Test
    fun `an empty drive account has nothing to apply`() {
        assertFalse(DriveRestorePolicy.changesAnything(JSONObject(), JSONObject()))
    }

    @Test
    fun `a non-empty setup keeps its own source details and settings`() {
        val local = payload(
            "playlists" to playlists(source("a", name = "Mine", password = "local")),
            "show_channel_logos" to bool(true),
        )
        val remote = payload(
            "playlists" to playlists(source("a", name = "Other", password = "remote"), source("b")),
            "show_channel_logos" to bool(false),
        )

        val target = DriveRestorePolicy.target(local, remote)
        val a = playlist(target, "a")

        assertEquals(listOf("a", "b"), ids(target))
        assertEquals("Mine", a.getString("name"))
        assertEquals("local", a.getString("xtreamPassword"))
        assertTrue(target.getJSONObject("show_channel_logos").getBoolean("v"))
    }

    @Test
    fun `a drive copy cannot remove a local source`() {
        val local = payload("playlists" to playlists(source("a"), source("b")))
        val remote = payload("playlists" to playlists(source("a")))

        assertEquals(listOf("a", "b"), ids(DriveRestorePolicy.target(local, remote)))
    }

    @Test
    fun `an empty drive copy changes nothing`() {
        val local = payload("playlists" to playlists(source("a")))

        assertEquals(listOf("a"), ids(DriveRestorePolicy.target(local, JSONObject())))
        assertFalse(DriveRestorePolicy.changesAnything(local, JSONObject()))
    }

    @Test
    fun `the same setup is not applied twice`() {
        val local = payload(
            "playlists" to playlists(source("a")),
            "show_channel_logos" to bool(true),
        )

        assertFalse(DriveRestorePolicy.changesAnything(local, JSONObject(local.toString())))
    }

    private fun source(id: String, name: String = id, password: String? = null): JSONObject =
        JSONObject().put("id", id).put("name", name).apply {
            if (password != null) put("xtreamPassword", password)
        }

    private fun payload(vararg entries: Pair<String, JSONObject>): JSONObject = JSONObject().apply {
        entries.forEach { (key, value) -> put(key, value) }
    }

    private fun playlists(vararg sources: JSONObject): JSONObject =
        JSONObject().put("t", "str").put("v", JSONArray(sources.toList()).toString())

    private fun bool(value: Boolean): JSONObject = JSONObject().put("t", "b").put("v", value)

    private fun ids(data: JSONObject): List<String> {
        val raw = data.optJSONObject("playlists")?.optString("v").orEmpty()
        if (raw.isBlank()) return emptyList()
        val array = JSONArray(raw)
        return (0 until array.length()).map { array.getJSONObject(it).getString("id") }
    }

    private fun playlist(data: JSONObject, id: String): JSONObject {
        val array = JSONArray(data.getJSONObject("playlists").getString("v"))
        return (0 until array.length()).map { array.getJSONObject(it) }.first { it.getString("id") == id }
    }
}
