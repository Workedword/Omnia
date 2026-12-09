package com.nuvio.tv.core.sync.addon

/**
 * Wire protocol used for the add-on list. V2 is the snapshot/CAS protocol; V1 is the legacy
 * whole-list replace against the `addons` table, kept so an older backend still works.
 */
enum class AddonSyncProtocol {
    V1,
    V2
}

/** One add-on as the server stores it, with the server's own ordering. */
data class RemoteAddon(
    val url: String,
    val name: String? = null,
    val enabled: Boolean = true,
    val sortOrder: Int = 0
)

/**
 * An authoritative read of a profile's remote add-on list.
 *
 * [complete] is true only when the read covered the whole list for the profile (a V2 snapshot,
 * or a successful V1 table read). Reconciliation that removes local add-ons must require it:
 * a failed or partial read must never be treated as "the remote list is empty".
 */
data class RemoteAddonSnapshot(
    val addons: List<RemoteAddon>,
    val revision: String?,
    val protocol: AddonSyncProtocol,
    val complete: Boolean
) {
    val urls: List<String>
        get() = addons.sortedBy { it.sortOrder }.map { it.url }
}

/** Result of a V2 push: either the local list was accepted, or the server had moved on. */
data class RemoteAddonPushResponse(
    val conflict: Boolean,
    val snapshot: RemoteAddonSnapshot
)

sealed interface AddonPushOutcome {
    /** The push was accepted (or skipped because the profile shares the primary add-ons). */
    data object Pushed : AddonPushOutcome

    /**
     * The server rejected the expected revision. [snapshot] is the server's current list and
     * must be reconciled locally instead of overwriting the newer remote state.
     */
    data class ConflictResolved(val snapshot: RemoteAddonSnapshot) : AddonPushOutcome
}
