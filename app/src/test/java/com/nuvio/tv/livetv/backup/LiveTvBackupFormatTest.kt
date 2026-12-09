package com.nuvio.tv.livetv.backup

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The local backup file: a plain setup, a passphrase-protected one, and the files that must be
 * refused instead of applied.
 */
class LiveTvBackupFormatTest {

    private fun setup(): JSONObject {
        val playlists = JSONArray()
            .put(
                JSONObject()
                    .put("id", "p1").put("name", "Provider").put("url", "http://provider/playlist")
                    .put("xtreamServer", "provider.example").put("xtreamUsername", "user1")
                    .put("xtreamPassword", "hunter2").put("importVod", true).put("importLive", true)
            )
            .put(JSONObject().put("id", "p2").put("name", "Other").put("url", "http://other/playlist"))
        val epgs = JSONArray().put(JSONObject().put("id", "e1").put("name", "Guide").put("url", "http://guide/epg"))
        val favourites = JSONArray(listOf("chan|one", "chan|two"))
        val groups = JSONArray().put(
            JSONObject().put("id", "g1").put("name", "Favourites").put("keys", JSONArray(listOf("chan|one")))
        )
        return JSONObject()
            .put("playlists", JSONObject().put("t", "str").put("v", playlists.toString()))
            .put("epg_sources", JSONObject().put("t", "str").put("v", epgs.toString()))
            .put("favorites", JSONObject().put("t", "str").put("v", favourites.toString()))
            .put("custom_groups", JSONObject().put("t", "str").put("v", groups.toString()))
            .put("hidden_channels", JSONObject().put("t", "s").put("v", JSONArray(listOf("chan|nine"))))
            .put("show_channel_logos", JSONObject().put("t", "b").put("v", true))
            .put("parental_pin", JSONObject().put("t", "str").put("v", "1234"))
    }

    private fun assertSameSetup(expected: JSONObject, actual: JSONObject) {
        assertEquals(expected.keys().asSequence().toSet(), actual.keys().asSequence().toSet())
        expected.keys().forEach { key ->
            assertEquals(key, expected.optJSONObject(key)?.toString(), actual.optJSONObject(key)?.toString())
        }
    }

    @Test
    fun plainRoundTripKeepsTheWholeSetup() {
        val original = setup()
        val text = LiveTvBackupFormat.encode(original, passphrase = null, createdAt = 1_700_000_000_000L)

        val decoded = LiveTvBackupFormat.decode(text)
        assertTrue("plain backup must decode", decoded is LiveTvBackupFormat.Decoded.Ok)
        decoded as LiveTvBackupFormat.Decoded.Ok
        assertFalse(decoded.encrypted)
        assertEquals(1_700_000_000_000L, decoded.createdAt)
        assertSameSetup(original, decoded.payload)

        val summary = LiveTvBackupFormat.summary(decoded.payload)
        assertEquals(2, summary.playlists)
        assertEquals(1, summary.epgSources)
        assertEquals(1, summary.groups)
        assertEquals(2, summary.favourites)
    }

    @Test
    fun passphraseRoundTripEncryptsAndRestoresTheSetup() {
        val text = LiveTvBackupFormat.encode(setup(), passphrase = "correct horse battery")

        // Nothing of the setup (least of all the provider password) is readable in the file.
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("provider/playlist"))
        assertFalse(text.contains("\"payload\""))

        assertTrue(
            "an encrypted backup must ask for the passphrase",
            LiveTvBackupFormat.decode(text) is LiveTvBackupFormat.Decoded.NeedsPassphrase
        )
        val decoded = LiveTvBackupFormat.decode(text, "correct horse battery")
        assertTrue(decoded is LiveTvBackupFormat.Decoded.Ok)
        decoded as LiveTvBackupFormat.Decoded.Ok
        assertTrue(decoded.encrypted)
        assertSameSetup(setup(), decoded.payload)
    }

    @Test
    fun aWrongPassphraseIsRefused() {
        val text = LiveTvBackupFormat.encode(setup(), passphrase = "correct horse battery")

        val wrong = LiveTvBackupFormat.decode(text, "wrong passphrase")
        assertTrue("a wrong key must not open the file", wrong is LiveTvBackupFormat.Decoded.Invalid)
        assertEquals(LiveTvBackupFormat.Reason.WRONG_PASSPHRASE, (wrong as LiveTvBackupFormat.Decoded.Invalid).reason)
    }

    @Test
    fun corruptOrForeignFilesAreRefused() {
        fun refused(decoded: LiveTvBackupFormat.Decoded) {
            assertTrue("must not apply: $decoded", decoded is LiveTvBackupFormat.Decoded.Invalid)
        }

        refused(LiveTvBackupFormat.decode("this is not a backup"))
        refused(LiveTvBackupFormat.decode(""))
        refused(LiveTvBackupFormat.decode("{}"))
        refused(
            LiveTvBackupFormat.decode(
                JSONObject()
                    .put("format", LiveTvBackupFormat.FORMAT)
                    .put("version", 99)
                    .put("createdAt", 1L)
                    .put("encrypted", false)
                    .put("payload", setup())
                    .toString()
            )
        )
        refused(
            LiveTvBackupFormat.decode(
                JSONObject()
                    .put("format", LiveTvBackupFormat.FORMAT)
                    .put("version", 1)
                    .put("createdAt", 1L)
                    .put("encrypted", false)
                    .put("payload", JSONObject())
                    .toString()
            )
        )

        // A truncated encrypted file, and one whose ciphertext was edited.
        val encrypted = LiveTvBackupFormat.encode(setup(), passphrase = "secret")
        val cut = encrypted.take(encrypted.length - 8) + "\"}}"
        refused(LiveTvBackupFormat.decode(cut, "secret"))
        val tampered = encrypted.replaceFirst("\"data\": \"", "\"data\": \"00")
        assertTrue(
            "edited bytes must not decode",
            LiveTvBackupFormat.decode(tampered, "secret") is LiveTvBackupFormat.Decoded.Invalid
        )
    }

    @Test
    fun everyStoredKeyTypeAndEveryProfilesCopySurviveTheFile() {
        val payload = JSONObject()
            .put("show_channel_logos", JSONObject().put("t", "b").put("v", true))
            .put("banner_seconds", JSONObject().put("t", "i").put("v", 7))
            .put("last_updated", JSONObject().put("t", "l").put("v", 1_700_000_000_123L))
            .put("hidden_groups", JSONObject().put("t", "s").put("v", JSONArray(listOf("News", "Sport"))))
            .put("playlists", JSONObject().put("t", "str").put("v", "[]"))
            .put("favorites_p2", JSONObject().put("t", "str").put("v", JSONArray(listOf("chan|kid")).toString()))
            .put("hidden_channels_p3", JSONObject().put("t", "s").put("v", JSONArray(listOf("chan|adult"))))

        val decoded = LiveTvBackupFormat.decode(
            LiveTvBackupFormat.encode(payload, passphrase = null, createdAt = 1L)
        )
        decoded as LiveTvBackupFormat.Decoded.Ok
        assertSameSetup(payload, decoded.payload)
    }

    @Test
    fun summaryCountsAGroupOnceAcrossOrderNamesAndHiddenLists() {
        val payload = setup()
            .put("group_order", JSONObject().put("t", "str").put("v", JSONArray(listOf("Sport", "News", "Movies")).toString()))
            .put("group_names", JSONObject().put("t", "str").put("v", JSONObject().put("Sport", "My sports").toString()))
            .put("hidden_groups", JSONObject().put("t", "s").put("v", JSONArray(listOf("Movies", "Adult"))))

        val summary = LiveTvBackupFormat.summary(payload)

        // Sport, News, Movies (custom g1 + hidden Movies count once each) and Adult.
        assertEquals(5, summary.groups)
        assertEquals(2, summary.playlists)
        assertEquals(1, summary.epgSources)
        assertEquals(2, summary.favourites)
    }

    @Test
    fun aDriveCopyStillDecodesAsASetup() {
        val driveCopy = JSONObject()
            .put("savedAt", 1_700_000_000_000L)
            .put("data", setup())

        val decoded = LiveTvBackupFormat.decode(driveCopy.toString())
        decoded as LiveTvBackupFormat.Decoded.Ok
        assertEquals(1_700_000_000_000L, decoded.createdAt)
        assertSameSetup(setup(), decoded.payload)
    }

    @Test
    fun mergeKeepsLocalKeysTheFileDoesNotMention() {
        val local = setup().put("epg_overrides", JSONObject().put("t", "str").put("v", JSONObject().put("chan|one", "g1|1").toString()))
        val merged = LiveTvBackupFormat.merge(local, JSONObject().put("playlists", JSONObject().put("t", "str").put("v", "[]")))

        assertTrue(merged.has("epg_overrides"))
        assertTrue(merged.has("parental_pin"))
        assertSameSetup(setup().put("epg_overrides", local.getJSONObject("epg_overrides")), merged)
    }

    @Test
    fun mergeAddsSourcesAndFavouritesWithoutReplacingThisTv() {
        val local = setup()
        val otherPlaylist = JSONObject().put("id", "p3").put("name", "New provider").put("url", "http://new/playlist")
        val other = JSONObject()
            .put(
                "playlists",
                JSONObject().put("t", "str").put("v", JSONArray().put(
                    JSONObject().put("id", "p1").put("name", "Renamed elsewhere").put("url", "http://provider/playlist")
                ).put(otherPlaylist).toString())
            )
            .put("favorites", JSONObject().put("t", "str").put("v", JSONArray(listOf("chan|three")).toString()))
            .put("hidden_channels", JSONObject().put("t", "s").put("v", JSONArray(listOf("chan|ten"))))
            .put("show_channel_logos", JSONObject().put("t", "b").put("v", false))
            .put("parental_pin", JSONObject().put("t", "str").put("v", "9999"))

        val merged = LiveTvBackupFormat.merge(local, other)

        // This TV's playlist details and settings are never replaced by the file's.
        val playlists = JSONArray(merged.getJSONObject("playlists").getString("v"))
        assertEquals(3, playlists.length())
        val p1 = (0 until playlists.length()).map { playlists.getJSONObject(it) }.first { it.getString("id") == "p1" }
        assertEquals("Provider", p1.getString("name"))
        assertEquals("hunter2", p1.getString("xtreamPassword"))
        assertEquals(true, merged.getJSONObject("show_channel_logos").getBoolean("v"))
        assertEquals("1234", merged.getJSONObject("parental_pin").getString("v"))

        // Additions from the file are kept.
        assertEquals(
            setOf("chan|one", "chan|two", "chan|three"),
            JSONArray(merged.getJSONObject("favorites").getString("v")).let { a ->
                (0 until a.length()).map { a.getString(it) }.toSet()
            }
        )
        assertEquals(
            setOf("chan|nine", "chan|ten"),
            merged.getJSONObject("hidden_channels").getJSONArray("v").let { a ->
                (0 until a.length()).map { a.getString(it) }.toSet()
            }
        )
    }
}
