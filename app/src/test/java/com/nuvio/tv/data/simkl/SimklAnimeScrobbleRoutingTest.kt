package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.TrackingCatalogReference
import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A show opened from an IMDb-based catalog has no anime prefix on its video ID, so it reaches the
 * TVDB-style fallback in resolveAnimeEpisodeForSimkl. These fixtures cover the two library shapes
 * that fallback has to tell apart: an anime-only entry, where the anime IDs are the only way to
 * reach the record, and an anime that also has a separate TV entry.
 */
class SimklAnimeScrobbleRoutingTest {
    @Test
    fun `anime-only match keeps the anime ids and scrobbles under the anime key`() {
        val snapshot = SimklSyncSnapshot(entries = listOf(animeEntry()))
        val reference = enrichedReference(snapshot)

        assertFalse(snapshot.hasSeparateShowEntryFor(reference))
        val resolved = reference.resolveAnimeEpisodeForSimkl(
            hasSeparateShowEntry = snapshot.hasSeparateShowEntryFor(reference)
        )
        assertEquals(39687L, resolved.ids.simkl ?: -1L)
        assertEquals(16498L, resolved.ids.mal ?: -1L)
        assertEquals(1, resolved.episode?.season)
        assertEquals(8, resolved.episode?.number)

        val body = buildSimklScrobbleBody(TrackingScrobbleEvent(resolved, 82.0)).asJsonObject()
        val anime = body.getValue("anime").jsonObject
        assertEquals(39687, anime.getValue("ids").jsonObject.getValue("simkl").jsonPrimitive.content.toInt())
        assertEquals(1, body.getValue("episode").jsonObject.getValue("season").jsonPrimitive.content.toInt())
        assertEquals(8, body.getValue("episode").jsonObject.getValue("number").jsonPrimitive.content.toInt())
        assertNull(body["show"])
    }

    @Test
    fun `anime with a separate tv entry continues to scrobble under the show key`() {
        val snapshot = SimklSyncSnapshot(entries = listOf(animeEntry(), showEntry()))
        val reference = enrichedReference(snapshot)

        assertTrue(snapshot.hasSeparateShowEntryFor(reference))
        val resolved = reference.resolveAnimeEpisodeForSimkl(
            hasSeparateShowEntry = snapshot.hasSeparateShowEntryFor(reference)
        )
        assertNull(resolved.ids.simkl)
        assertNull(resolved.ids.mal)
        assertEquals("tt2560140", resolved.ids.imdb)

        val body = buildSimklScrobbleBody(TrackingScrobbleEvent(resolved, 82.0)).asJsonObject()
        val show = body.getValue("show").jsonObject
        assertEquals("tt2560140", show.getValue("ids").jsonObject.getValue("imdb").jsonPrimitive.content)
        assertEquals(1, body.getValue("episode").jsonObject.getValue("season").jsonPrimitive.content.toInt())
        assertEquals(8, body.getValue("episode").jsonObject.getValue("number").jsonPrimitive.content.toInt())
        assertNull(body["anime"])
    }

    private fun enrichedReference(snapshot: SimklSyncSnapshot): TrackingMediaReference {
        val fromCatalog = TrackingMediaReference(
            kind = TrackingMediaKind.ANIME,
            title = "Attack on Titan",
            ids = TrackingExternalIds(imdb = "tt2560140"),
            episode = TrackingEpisode(season = 1, number = 8),
            catalog = TrackingCatalogReference(
                contentId = "tt2560140",
                contentType = "series",
                videoId = "tt2560140:1:8"
            )
        )
        return snapshot.enrichMediaReference(fromCatalog)
    }

    private fun animeEntry() = SimklLibraryEntry(
        mediaType = SimklMediaType.ANIME,
        show = media(39687, imdb = "tt2560140", mal = 16498, anidb = 9541)
    )

    private fun showEntry() = SimklLibraryEntry(
        mediaType = SimklMediaType.SHOWS,
        show = media(2090, imdb = "tt2560140", tvdb = "267440")
    )

    private fun media(
        simkl: Long,
        imdb: String? = null,
        tvdb: String? = null,
        mal: Long? = null,
        anidb: Long? = null
    ) = SimklMedia(
        title = "Attack on Titan",
        year = 2013,
        ids = buildJsonObject {
            put("simkl", simkl)
            imdb?.let { put("imdb", it) }
            tvdb?.let { put("tvdb", it) }
            mal?.let { put("mal", it) }
            anidb?.let { put("anidb", it) }
        }
    )

    private fun String.asJsonObject() =
        SimklTestJson.parseToJsonElement(this).jsonObject
}

private val SimklTestJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
