package com.nuvio.tv.core.sync.addon

/**
 * Server side of add-on sync. Kept as an interface so the protocol decisions in
 * [com.nuvio.tv.core.sync.AddonSyncService] can be unit-tested without a Supabase client.
 */
interface AddonSyncRemoteDataSource {

    /**
     * Read the whole add-on list with its revision using the V2 protocol.
     * Throws [V2Unavailable] when the backend predates the V2 functions.
     */
    suspend fun pullSnapshot(ownerId: String, profileId: Int): RemoteAddonSnapshot

    /** Read the whole add-on list the legacy way (no revision). */
    suspend fun pullLegacy(ownerId: String, profileId: Int): List<RemoteAddon>

    /**
     * Compare-and-set push. The response carries the current snapshot in both outcomes, so the
     * caller can keep the new revision and reconcile after a conflict.
     */
    suspend fun pushSnapshot(
        ownerId: String,
        profileId: Int,
        expectedRevision: String,
        addons: List<RemoteAddon>
    ): RemoteAddonPushResponse

    /**
     * Legacy whole-list replace. Throws [V2Required] when the server refuses it because the
     * profile has already accepted a V2 write.
     */
    suspend fun pushLegacy(
        profileId: Int,
        addons: List<RemoteAddon>
    )

    /** The backend has no V2 add-on functions; the legacy protocol is the only option. */
    class V2Unavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** The legacy push was rejected because this profile now requires safe (V2) sync. */
    class V2Required(message: String, cause: Throwable? = null) : Exception(message, cause)
}
