package com.nuvio.tv.core.sync

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.addon.AddonPushOutcome
import com.nuvio.tv.core.sync.addon.AddonSyncProtocol
import com.nuvio.tv.core.sync.addon.AddonSyncRemoteDataSource
import com.nuvio.tv.core.sync.addon.RemoteAddon
import com.nuvio.tv.core.sync.addon.RemoteAddonSnapshot
import com.nuvio.tv.data.local.AddonPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "AddonSyncService"

/**
 * Add-on sync on the snapshot/CAS protocol.
 *
 * Pulls return an authoritative [RemoteAddonSnapshot] carrying the server revision; pushes send
 * that revision so the server can reject a write based on stale state, and a rejection returns the
 * newer snapshot instead of silently overwriting it. When the backend has no V2 functions the
 * legacy whole-list protocol is used, so this is not hard-wired to one server version.
 */
@Singleton
class AddonSyncService @Inject constructor(
    private val authManager: AuthManager,
    private val addonPreferences: AddonPreferences,
    private val profileManager: ProfileManager,
    private val remoteDataSource: AddonSyncRemoteDataSource
) {
    private val syncMutex = Mutex()

    /** Last revision seen per owner/profile. Guarded by [syncMutex]. */
    private val revisions = mutableMapOf<String, String>()

    /**
     * Read the complete remote add-on list for the active profile. The snapshot's [complete] flag
     * is what allows callers to remove local add-ons that are missing remotely.
     */
    suspend fun pullRemoteAddons(): Result<RemoteAddonSnapshot> = withContext(Dispatchers.IO) {
        try {
            Result.success(syncMutex.withLock { pullLocked() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pull add-ons from remote", e)
            Result.failure(e)
        }
    }

    /**
     * Push the local add-on list. On a revision conflict the returned snapshot is the server's
     * current list; callers must reconcile to it rather than pushing the stale list again.
     */
    suspend fun pushToRemote(): Result<AddonPushOutcome> = withContext(Dispatchers.IO) {
        try {
            if (sharesPrimaryAddons()) {
                Log.d(TAG, "Profile uses primary addons, skipping push")
                Result.success(AddonPushOutcome.Pushed)
            } else {
                val localAddons = readLocalAddons()
                Result.success(syncMutex.withLock { pushLocked(localAddons) })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push add-ons to remote", e)
            Result.failure(e)
        }
    }

    private suspend fun pullLocked(): RemoteAddonSnapshot {
        val target = resolveTarget()
        val snapshot = try {
            remoteDataSource.pullSnapshot(target.ownerId, target.profileId)
        } catch (e: AddonSyncRemoteDataSource.V2Unavailable) {
            Log.w(TAG, "Server has no safe add-on sync, falling back to the legacy protocol", e)
            RemoteAddonSnapshot(
                addons = remoteDataSource.pullLegacy(target.ownerId, target.profileId),
                revision = null,
                protocol = AddonSyncProtocol.V1,
                complete = true
            )
        }
        rememberRevision(target, snapshot)
        applyRemoteMetadata(snapshot)
        Log.d(
            TAG,
            "Pulled ${snapshot.addons.size} add-ons via ${snapshot.protocol} for profile ${target.profileId}"
        )
        return snapshot
    }

    private suspend fun pushLocked(localAddons: List<RemoteAddon>): AddonPushOutcome {
        val target = resolveTarget()
        val key = revisionKey(target)
        val knownRevision = revisions[key]
        if (knownRevision != null) {
            return pushWithRevision(target, knownRevision, localAddons)
        }

        // No revision in this process yet: read one first. That makes the write a compare-and-set
        // instead of a blind overwrite, and detects an old backend before it rejects the write.
        val snapshot = try {
            remoteDataSource.pullSnapshot(target.ownerId, target.profileId)
        } catch (e: AddonSyncRemoteDataSource.V2Unavailable) {
            Log.w(TAG, "Server has no safe add-on sync, pushing with the legacy protocol", e)
            return pushLegacy(target, localAddons)
        }
        rememberRevision(target, snapshot)
        val revision = revisions[key]
            ?: error("Add-on snapshot revision was not recorded")
        return pushWithRevision(target, revision, localAddons)
    }

    private suspend fun pushWithRevision(
        target: AddonTarget,
        revision: String,
        localAddons: List<RemoteAddon>
    ): AddonPushOutcome {
        val response = try {
            remoteDataSource.pushSnapshot(
                ownerId = target.ownerId,
                profileId = target.profileId,
                expectedRevision = revision,
                addons = localAddons
            )
        } catch (e: AddonSyncRemoteDataSource.V2Unavailable) {
            Log.w(TAG, "Server lost safe add-on sync, pushing with the legacy protocol", e)
            revisions.remove(revisionKey(target))
            return pushLegacy(target, localAddons)
        }

        val snapshot = response.snapshot
        rememberRevision(target, snapshot)
        applyRemoteMetadata(snapshot)
        if (response.conflict) {
            Log.w(
                TAG,
                "Add-on push conflicted for profile ${target.profileId}; taking the remote snapshot"
            )
            return AddonPushOutcome.ConflictResolved(snapshot)
        }
        Log.d(TAG, "Pushed ${localAddons.size} add-ons for profile ${target.profileId}")
        return AddonPushOutcome.Pushed
    }

    private suspend fun pushLegacy(
        target: AddonTarget,
        localAddons: List<RemoteAddon>
    ): AddonPushOutcome {
        return try {
            remoteDataSource.pushLegacy(target.profileId, localAddons)
            Log.d(
                TAG,
                "Pushed ${localAddons.size} add-ons with the legacy protocol for profile ${target.profileId}"
            )
            AddonPushOutcome.Pushed
        } catch (e: AddonSyncRemoteDataSource.V2Required) {
            Log.w(
                TAG,
                "Legacy add-on push rejected for profile ${target.profileId}; retrying with safe sync"
            )
            val snapshot = remoteDataSource.pullSnapshot(target.ownerId, target.profileId)
            rememberRevision(target, snapshot)
            val revision = snapshot.revision
                ?: error("Safe add-on snapshot did not carry a revision")
            pushWithRevision(target, revision, localAddons)
        }
    }

    private fun rememberRevision(target: AddonTarget, snapshot: RemoteAddonSnapshot) {
        val revision = snapshot.revision
        if (revision != null) {
            revisions[revisionKey(target)] = revision
        } else {
            revisions.remove(revisionKey(target))
        }
    }

    private suspend fun applyRemoteMetadata(snapshot: RemoteAddonSnapshot) {
        if (snapshot.addons.isEmpty()) return
        val nameMap = mutableMapOf<String, String>()
        val enabledMap = mutableMapOf<String, Boolean>()
        snapshot.addons.forEach { addon ->
            val canonicalUrl = canonicalizeUrl(addon.url)
            if (!addon.name.isNullOrBlank()) {
                nameMap[canonicalUrl] = addon.name
            }
            enabledMap[canonicalUrl] = addon.enabled
        }
        addonPreferences.setUserSetNames(nameMap)
        addonPreferences.setAddonEnabledStates(enabledMap)
    }

    private suspend fun readLocalAddons(): List<RemoteAddon> {
        val localUrls = addonPreferences.installedAddonUrls.first()
        val userSetNames = addonPreferences.userSetNames.first()
        val enabledStates = addonPreferences.addonEnabledStates.first()
        return localUrls.mapIndexed { index, url ->
            val canonicalUrl = canonicalizeUrl(url)
            RemoteAddon(
                url = url,
                name = (userSetNames[canonicalUrl] ?: userSetNames[url])?.takeIf { it.isNotBlank() },
                enabled = enabledStates[canonicalUrl] ?: true,
                sortOrder = index
            )
        }
    }

    private suspend fun resolveTarget(): AddonTarget {
        val ownerId = authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
            ?: throw IllegalStateException("Unable to resolve sync owner for addon sync")
        return AddonTarget(ownerId = ownerId, profileId = effectiveAddonProfileId())
    }

    private fun effectiveAddonProfileId(): Int {
        val activeProfile = profileManager.activeProfile
        return if (sharesPrimaryAddons()) 1 else profileManager.activeProfileId.value
    }

    private fun sharesPrimaryAddons(): Boolean {
        val activeProfile = profileManager.activeProfile
        return activeProfile != null && !activeProfile.isPrimary && activeProfile.usesPrimaryAddons
    }

    private fun revisionKey(target: AddonTarget): String = "${target.ownerId}:${target.profileId}"

    private fun canonicalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        val queryStart = trimmed.indexOf('?')
        val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
        val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
        val cleanPath = if (path.endsWith("/manifest.json", ignoreCase = true)) {
            path.dropLast("/manifest.json".length).trimEnd('/')
        } else {
            path.trimEnd('/')
        }
        return cleanPath + query
    }

    private data class AddonTarget(val ownerId: String, val profileId: Int)
}
