package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.addon.AddonPushOutcome
import com.nuvio.tv.core.sync.addon.AddonSyncProtocol
import com.nuvio.tv.core.sync.addon.AddonSyncRemoteDataSource
import com.nuvio.tv.core.sync.addon.RemoteAddon
import com.nuvio.tv.core.sync.addon.RemoteAddonPushResponse
import com.nuvio.tv.core.sync.addon.RemoteAddonSnapshot
import com.nuvio.tv.data.local.AddonPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AddonSyncServiceTest {

    private val localUrls = MutableStateFlow(
        listOf("https://one.example", "https://two.example")
    )
    private val localNames = MutableStateFlow<Map<String, String>>(emptyMap())
    private val localEnabled = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    private val preferences = mockk<AddonPreferences>(relaxed = true) {
        every { installedAddonUrls } returns localUrls
        every { userSetNames } returns localNames
        every { addonEnabledStates } returns localEnabled
    }

    private val authManager = mockk<AuthManager>(relaxed = true) {
        coEvery { getEffectiveUserId(any()) } returns OWNER
    }

    private val profileManager = mockk<ProfileManager>(relaxed = true) {
        every { activeProfileId } returns MutableStateFlow(2)
        every { activeProfile } returns null
    }

    @Test
    fun pullThenPushSendsTheSnapshotRevision() = runBlocking {
        val remote = FakeAddonRemote(
            snapshot = snapshot(REV_A, addon("https://remote.example", "Remote"))
        )
        val service = service(remote)

        val pulled = service.pullRemoteAddons().getOrThrow()

        assertEquals(AddonSyncProtocol.V2, pulled.protocol)
        assertEquals(REV_A, pulled.revision)
        assertTrue(pulled.complete)
        assertEquals(listOf("https://remote.example"), pulled.urls)

        val outcome = service.pushToRemote().getOrThrow()

        assertEquals(AddonPushOutcome.Pushed, outcome)
        assertEquals(REV_A, remote.lastPushRevision)
        assertEquals(
            listOf("https://one.example", "https://two.example"),
            remote.lastPushedAddons.map { it.url }
        )
        assertEquals(REV_B, remote.snapshot.revision)

        // The accepted write returned a new revision; the next push must use it.
        service.pushToRemote().getOrThrow()
        assertEquals(REV_B, remote.lastPushRevision)
    }

    @Test
    fun conflictReturnsTheRemoteSnapshotAndKeepsItsRevision() = runBlocking {
        val remote = FakeAddonRemote(
            snapshot = snapshot(REV_A, addon("https://remote.example", "Remote"))
        )
        val service = service(remote)
        service.pullRemoteAddons().getOrThrow()

        remote.conflict = snapshot(REV_C, addon("https://other-device.example", "Other device"))

        val outcome = service.pushToRemote().getOrThrow()

        assertTrue(outcome is AddonPushOutcome.ConflictResolved)
        val resolved = outcome as AddonPushOutcome.ConflictResolved
        assertEquals(REV_C, resolved.snapshot.revision)
        assertEquals(listOf("https://other-device.example"), resolved.snapshot.urls)

        // The conflict snapshot becomes the basis for the next write instead of a blind retry
        // with the stale revision.
        service.pushToRemote().getOrThrow()
        assertEquals(REV_C, remote.lastPushRevision)
    }

    @Test
    fun pullFallsBackToV1WhenServerHasNoV2Protocol() = runBlocking {
        val remote = FakeAddonRemote().apply {
            v2Available = false
            legacyAddons = listOf(addon("https://legacy.example", "Legacy"))
        }
        val service = service(remote)

        val pulled = service.pullRemoteAddons().getOrThrow()

        assertEquals(AddonSyncProtocol.V1, pulled.protocol)
        assertNull(pulled.revision)
        assertTrue(pulled.complete)
        assertEquals(listOf("https://legacy.example"), pulled.urls)

        val outcome = service.pushToRemote().getOrThrow()

        assertEquals(AddonPushOutcome.Pushed, outcome)
        assertTrue(remote.calls.contains("push_v1"))
        assertFalse(remote.calls.any { it.startsWith("push_v2") })
        assertEquals(
            listOf("https://one.example", "https://two.example"),
            remote.lastLegacyAddons.map { it.url }
        )
    }

    @Test
    fun legacyPushThatRequiresV2UpgradesAndPushesTheRevision() = runBlocking {
        val remote = FakeAddonRemote().apply {
            v2Available = false
            legacyAddons = listOf(addon("https://legacy.example", "Legacy"))
            legacyRequiresV2 = true
            onLegacyPush = {
                // The server refuses the legacy write but does offer V2.
                v2Available = true
                snapshot = snapshot(REV_A, addon("https://legacy.example", "Legacy"))
            }
        }
        val service = service(remote)
        service.pullRemoteAddons().getOrThrow()

        val outcome = service.pushToRemote().getOrThrow()

        assertEquals(AddonPushOutcome.Pushed, outcome)
        assertTrue(remote.calls.contains("push_v1"))
        assertTrue(remote.calls.contains("pull_v2"))
        assertEquals(REV_A, remote.lastPushRevision)
    }

    @Test
    fun networkFailureIsNotTreatedAsAnEmptyRemoteList() = runBlocking {
        val remote = FakeAddonRemote().apply {
            pullFailure = IOException("offline")
        }
        val service = service(remote)

        val result = service.pullRemoteAddons()

        assertTrue(result.isFailure)
        assertFalse(remote.calls.contains("pull_v1"))
        coVerify(exactly = 0) { preferences.setUserSetNames(any()) }
        coVerify(exactly = 0) { preferences.setAddonEnabledStates(any()) }
    }

    private fun service(remote: AddonSyncRemoteDataSource) = AddonSyncService(
        authManager = authManager,
        addonPreferences = preferences,
        profileManager = profileManager,
        remoteDataSource = remote
    )

    private fun addon(url: String, name: String? = null, enabled: Boolean = true, order: Int = 0) =
        RemoteAddon(url = url, name = name, enabled = enabled, sortOrder = order)

    private fun snapshot(revision: String, vararg addons: RemoteAddon) = RemoteAddonSnapshot(
        addons = addons.toList(),
        revision = revision,
        protocol = AddonSyncProtocol.V2,
        complete = true
    )

    private class FakeAddonRemote(
        var snapshot: RemoteAddonSnapshot = RemoteAddonSnapshot(
            addons = emptyList(),
            revision = REV_A,
            protocol = AddonSyncProtocol.V2,
            complete = true
        )
    ) : AddonSyncRemoteDataSource {
        val calls = mutableListOf<String>()
        var v2Available = true
        var legacyRequiresV2 = false
        var legacyAddons: List<RemoteAddon> = emptyList()
        var conflict: RemoteAddonSnapshot? = null
        var pullFailure: Exception? = null
        var onLegacyPush: (() -> Unit)? = null
        var lastPushRevision: String? = null
        var lastPushedAddons: List<RemoteAddon> = emptyList()
        var lastLegacyAddons: List<RemoteAddon> = emptyList()
        private var nextRevision = REV_B

        override suspend fun pullSnapshot(ownerId: String, profileId: Int): RemoteAddonSnapshot {
            calls += "pull_v2"
            pullFailure?.let { throw it }
            if (!v2Available) {
                throw AddonSyncRemoteDataSource.V2Unavailable("no v2")
            }
            return snapshot
        }

        override suspend fun pullLegacy(ownerId: String, profileId: Int): List<RemoteAddon> {
            calls += "pull_v1"
            return legacyAddons
        }

        override suspend fun pushSnapshot(
            ownerId: String,
            profileId: Int,
            expectedRevision: String,
            addons: List<RemoteAddon>
        ): RemoteAddonPushResponse {
            calls += "push_v2:$expectedRevision"
            val pendingConflict = conflict
            if (pendingConflict != null) {
                conflict = null
                snapshot = pendingConflict
                return RemoteAddonPushResponse(conflict = true, snapshot = pendingConflict)
            }
            lastPushRevision = expectedRevision
            lastPushedAddons = addons
            snapshot = snapshot.copy(addons = addons, revision = nextRevision)
            return RemoteAddonPushResponse(conflict = false, snapshot = snapshot)
        }

        override suspend fun pushLegacy(profileId: Int, addons: List<RemoteAddon>) {
            calls += "push_v1"
            lastLegacyAddons = addons
            onLegacyPush?.invoke()
            if (legacyRequiresV2) {
                throw AddonSyncRemoteDataSource.V2Required("requires v2")
            }
        }
    }

    private companion object {
        const val OWNER = "11111111-1111-1111-1111-111111111111"
        val REV_A = "a".repeat(64)
        val REV_B = "b".repeat(64)
        val REV_C = "c".repeat(64)
    }
}
