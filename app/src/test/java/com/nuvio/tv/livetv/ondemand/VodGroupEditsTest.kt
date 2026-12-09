package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.livetv.model.LiveUserState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Saving one source's On Demand groups from its own setup: this source's choices are written,
 * every other source's visibility, place, names and sorts are left exactly as they were.
 */
class VodGroupEditsTest {

    private fun entry(
        uid: String,
        defaultName: String = uid,
        name: String = defaultName,
        visible: Boolean = true,
        sort: String? = null
    ) = VodGroupEntry(
        uid = uid,
        defaultName = defaultName,
        name = name,
        visible = visible,
        kind = VodKind.MOVIE,
        sort = sort
    )

    @Test
    fun otherSourcesKeepTheirHiddenGroupsOrderNamesAndSorts() {
        val user = LiveUserState(
            vodGroupOrder = listOf("movie:a:1", "series:b:1", "movie:a:2"),
            vodHiddenCategories = setOf("series:b:1"),
            vodGroupNames = mapOf("series:b:1" to "B", "movie:a:1" to "Old A"),
            vodSorts = mapOf("series:b:1" to "NEWEST", "movie:a:1" to "OLDEST")
        )

        val edits = vodGroupEditsFor(
            playlistId = "a",
            entries = listOf(
                entry("movie:a:2", defaultName = "A2", name = "A2 renamed", visible = false, sort = "OLDEST"),
                entry("movie:a:1", defaultName = "A1")
            ),
            allUids = listOf("movie:a:1", "movie:a:2", "series:b:1"),
            user = user
        )

        assertEquals(setOf("series:b:1", "movie:a:2"), edits.hidden)
        assertEquals(listOf("movie:a:2", "movie:a:1", "series:b:1"), edits.order)
        assertEquals(mapOf("series:b:1" to "B", "movie:a:2" to "A2 renamed"), edits.names)
        assertEquals(mapOf("series:b:1" to "NEWEST", "movie:a:2" to "OLDEST"), edits.sorts)
    }

    @Test
    fun thisSourcesGroupsKeepTheirPlaceAmongTheOtherSources() {
        val edits = vodGroupEditsFor(
            playlistId = "a",
            entries = listOf(entry("movie:a:2"), entry("movie:a:1")),
            allUids = listOf("movie:a:1", "movie:a:2", "series:b:1", "series:c:1"),
            user = LiveUserState(
                vodGroupOrder = listOf("series:b:1", "movie:a:1", "series:c:1", "movie:a:2")
            )
        )

        assertEquals(listOf("series:b:1", "movie:a:2", "movie:a:1", "series:c:1"), edits.order)
    }

    @Test
    fun showingEveryGroupClearsOnlyThisSourcesHiddenOnes() {
        val edits = vodGroupEditsFor(
            playlistId = "a",
            entries = listOf(entry("movie:a:1", visible = true)),
            allUids = listOf("movie:a:1"),
            user = LiveUserState(vodHiddenCategories = setOf("movie:a:1", "series:b:1"))
        )

        assertEquals(setOf("series:b:1"), edits.hidden)
    }

    @Test
    fun aSourceWithNoSavedOrderIsAddedAfterTheOthers() {
        val edits = vodGroupEditsFor(
            playlistId = "a",
            entries = listOf(entry("movie:a:1"), entry("movie:a:2")),
            allUids = listOf("movie:a:1", "movie:a:2"),
            user = LiveUserState(vodGroupOrder = listOf("series:b:1"))
        )

        assertEquals(listOf("series:b:1", "movie:a:1", "movie:a:2"), edits.order)
    }
}
