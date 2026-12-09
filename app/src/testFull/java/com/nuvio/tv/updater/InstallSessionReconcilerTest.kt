package com.nuvio.tv.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallSessionReconcilerTest {
    private val now = 1_800_000_000_000L

    @Test
    fun `recorded session left by an earlier process becomes stale after the grace period`() {
        val created = now - InstallSessionReconciler.STALE_AFTER_MS

        assertEquals(
            listOf(17),
            InstallSessionReconciler.staleSessionIds(mapOf(17 to created), setOf(17), now)
        )
    }

    @Test
    fun `a session that is still being written is left alone`() {
        val created = now - InstallSessionReconciler.STALE_AFTER_MS + 1_000L

        assertTrue(InstallSessionReconciler.staleSessionIds(mapOf(17 to created), setOf(17), now).isEmpty())
    }

    @Test
    fun `a recorded session the installer no longer lists is only forgotten`() {
        val created = now - InstallSessionReconciler.STALE_AFTER_MS * 2

        assertTrue(InstallSessionReconciler.staleSessionIds(mapOf(17 to created), emptySet(), now).isEmpty())
        assertEquals(
            setOf(17),
            InstallSessionReconciler.finishedSessionIds(mapOf(17 to created), emptySet())
        )
    }

    @Test
    fun `listed sessions this app never recorded are not touched`() {
        assertTrue(InstallSessionReconciler.staleSessionIds(emptyMap(), setOf(17, 18), now).isEmpty())
    }

    @Test
    fun `only stale sessions in the installer list are chosen and they are ordered`() {
        val stale = now - InstallSessionReconciler.STALE_AFTER_MS
        val fresh = now - 1_000L
        val recorded = mapOf(30 to stale, 22 to stale, 41 to fresh)

        assertEquals(
            listOf(22, 30),
            InstallSessionReconciler.staleSessionIds(recorded, setOf(22, 30, 41), now)
        )
    }

    @Test
    fun `a clock that moved backwards does not make a session stale`() {
        val recorded = now + 60_000L

        assertTrue(InstallSessionReconciler.staleSessionIds(mapOf(17 to recorded), setOf(17), now).isEmpty())
    }
}
