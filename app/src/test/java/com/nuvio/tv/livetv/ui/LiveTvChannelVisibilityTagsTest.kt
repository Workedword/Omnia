package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvChannelVisibilityTagsTest {
    private fun channel(key: String, group: String) = LiveChannel(
        key = key,
        sourceId = "src",
        sourceName = "Source",
        name = key,
        tvgId = null,
        tvgName = null,
        logo = null,
        groupId = group,
        group = group,
        number = 0,
        url = "http://example/$key"
    )

    @Test
    fun `tag filter hides matching groups but keeps favorites`() {
        val channels = listOf(
            channel("fav", "AR | Arabic"),
            channel("other", "AR | Arabic"),
            channel("arena", "Arena")
        )
        val user = LiveUserState(favorites = listOf("fav"), groupTagFilters = setOf("AR"))

        val visible = liveTvChannelVisibility(channels, user, LiveTvSettings()).visible

        assertEquals(setOf("fav", "arena"), visible.map { it.key }.toSet())
    }

    @Test
    fun `no tag filter leaves every channel`() {
        val channels = listOf(channel("one", "AR | Arabic"), channel("two", "Arena"))

        val visible = liveTvChannelVisibility(channels, LiveUserState(), LiveTvSettings()).visible

        assertEquals(setOf("one", "two"), visible.map { it.key }.toSet())
    }

    @Test
    fun `hidden playlist removes all of its channels`() {
        val channels = listOf(
            channel("one", "A").copy(sourceId = "hidden"),
            channel("two", "B").copy(sourceId = "shown")
        )
        val user = LiveUserState(hiddenPlaylists = setOf("hidden"))

        val visible = liveTvChannelVisibility(channels, user, LiveTvSettings()).visible

        assertEquals(setOf("two"), visible.map { it.key }.toSet())
    }

    @Test
    fun `hide adult content removes matching groups and channels from the lists with the lock on`() {
        val channels = listOf(
            channel("in-adult-group", "Adult").copy(name = "Late Show"),
            channel("adult-named", "News").copy(name = "XXX Report"),
            channel("news", "News")
        )
        val settings = LiveTvSettings(parentalPin = "1234", lockAdultContent = true, hideAdultContent = true)

        val visibility = liveTvChannelVisibility(channels, LiveUserState(), settings)

        assertEquals(setOf("news"), visibility.visible.map { it.key }.toSet())
        assertEquals(setOf("News"), visibility.shown.map { it.group }.toSet())
        assertTrue(visibility.lockedIds.isEmpty())
    }
}
