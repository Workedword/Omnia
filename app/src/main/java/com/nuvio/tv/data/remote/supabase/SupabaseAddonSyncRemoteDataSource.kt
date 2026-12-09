package com.nuvio.tv.data.remote.supabase

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.core.sync.addon.AddonSyncProtocol
import com.nuvio.tv.core.sync.addon.AddonSyncRemoteDataSource
import com.nuvio.tv.core.sync.addon.RemoteAddon
import com.nuvio.tv.core.sync.addon.RemoteAddonPushResponse
import com.nuvio.tv.core.sync.addon.RemoteAddonSnapshot
import com.nuvio.tv.core.sync.putSyncOriginClientId
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

private const val PULL_V2_RPC = "sync_pull_addons_v2"
private const val PUSH_V2_RPC = "sync_push_addons_v2"
private const val PUSH_LEGACY_RPC = "sync_push_addons"
private const val ADDONS_TABLE = "addons"

/** PostgREST/Postgres codes used when an RPC does not exist on the backend. */
private val MISSING_FUNCTION_CODES = setOf("PGRST202", "42883")

@Singleton
class SupabaseAddonSyncRemoteDataSource @Inject constructor(
    private val postgrest: Postgrest,
    private val authManager: AuthManager,
    private val syncClientIdentity: SyncClientIdentity
) : AddonSyncRemoteDataSource {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    override suspend fun pullSnapshot(ownerId: String, profileId: Int): RemoteAddonSnapshot {
        val params = buildJsonObject {
            put("p_expected_owner", ownerId)
            put("p_profile_id", profileId)
        }
        val result = v2Call {
            postgrest.rpc(PULL_V2_RPC, params)
        }
        val dto = decodeObject<AddonSnapshotDto>(result.data)
            ?: error("Add-on snapshot response was empty")
        return dto.toSnapshot()
    }

    override suspend fun pullLegacy(ownerId: String, profileId: Int): List<RemoteAddon> {
        val rows = withJwtRefreshRetry {
            postgrest.from(ADDONS_TABLE)
                .select { filter {
                    eq("user_id", ownerId)
                    eq("profile_id", profileId)
                } }
                .decodeList<SupabaseAddon>()
        }
        return rows
            .sortedBy { it.sortOrder }
            .map { addon ->
                RemoteAddon(
                    url = addon.url,
                    name = addon.name?.takeIf { it.isNotBlank() },
                    enabled = addon.enabled,
                    sortOrder = addon.sortOrder
                )
            }
    }

    override suspend fun pushSnapshot(
        ownerId: String,
        profileId: Int,
        expectedRevision: String,
        addons: List<RemoteAddon>
    ): RemoteAddonPushResponse {
        val params = buildJsonObject {
            put("p_addons", addonsJson(addons))
            put("p_expected_revision", expectedRevision)
            put("p_expected_owner", ownerId)
            put("p_profile_id", profileId)
            putSyncOriginClientId(syncClientIdentity)
        }
        val result = v2Call {
            postgrest.rpc(PUSH_V2_RPC, params)
        }
        val dto = decodeObject<AddonPushResponseDto>(result.data)
            ?: error("Add-on push response was empty")
        val snapshot = dto.snapshot?.toSnapshot()
            ?: error("Add-on push response carried no snapshot")
        return RemoteAddonPushResponse(conflict = dto.conflict, snapshot = snapshot)
    }

    override suspend fun pushLegacy(
        profileId: Int,
        addons: List<RemoteAddon>
    ) {
        val params = buildJsonObject {
            put("p_addons", addonsJson(addons))
            put("p_profile_id", profileId)
            putSyncOriginClientId(syncClientIdentity)
        }
        try {
            withJwtRefreshRetry {
                postgrest.rpc(PUSH_LEGACY_RPC, params)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isV2Required(e)) {
                throw AddonSyncRemoteDataSource.V2Required(
                    "This profile requires safe add-on sync",
                    e
                )
            }
            throw e
        }
    }

    private fun addonsJson(addons: List<RemoteAddon>) = buildJsonArray {
        addons.forEachIndexed { index, addon ->
            addJsonObject {
                put("url", addon.url)
                put("sort_order", index)
                put("enabled", addon.enabled)
                if (!addon.name.isNullOrBlank()) {
                    put("name", addon.name)
                }
            }
        }
    }

    private suspend fun <T> withJwtRefreshRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (!authManager.refreshSessionIfJwtExpired(e)) throw e
            block()
        }
    }

    /**
     * V2 calls translate "the backend does not have that function" into [V2Unavailable] so the
     * caller can fall back to the legacy protocol. Any other failure (network, auth, RLS) stays
     * a failure: falling back would turn an unreadable remote into an empty one.
     */
    private suspend fun <T> v2Call(block: suspend () -> T): T {
        return try {
            withJwtRefreshRetry(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isMissingFunction(e)) {
                throw AddonSyncRemoteDataSource.V2Unavailable(
                    "This server does not support safe add-on sync",
                    e
                )
            }
            throw e
        }
    }

    private fun isMissingFunction(error: Throwable): Boolean {
        val code = (error as? PostgrestRestException)?.code
        if (code != null && code in MISSING_FUNCTION_CODES) return true
        val message = error.message.orEmpty()
        return message.contains("PGRST202") ||
            message.contains("42883") ||
            message.contains("Could not find the function", ignoreCase = true)
    }

    private fun isV2Required(error: Throwable): Boolean {
        val code = (error as? PostgrestRestException)?.code
        if (code == "PT409") return true
        return error.message.orEmpty().contains("Update Omnia to use safe add-on sync")
    }

    private inline fun <reified T> decodeObject(body: String): T? {
        if (body.isBlank()) return null
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val objectElement = when (element) {
            is JsonObject -> element
            is JsonArray -> element.firstOrNull() as? JsonObject
            else -> null
        } ?: return null
        return json.decodeFromJsonElement(objectElement)
    }

    @Serializable
    private data class AddonSnapshotDto(
        val revision: String? = null,
        val addons: List<AddonEntryDto> = emptyList()
    ) {
        fun toSnapshot(): RemoteAddonSnapshot {
            val snapshotRevision = revision
                ?: error("Add-on snapshot is missing its revision")
            return RemoteAddonSnapshot(
                addons = addons
                    .sortedBy { it.sortOrder }
                    .map { entry ->
                        RemoteAddon(
                            url = entry.url,
                            name = entry.name?.takeIf { it.isNotBlank() },
                            enabled = entry.enabled,
                            sortOrder = entry.sortOrder
                        )
                    },
                revision = snapshotRevision,
                protocol = AddonSyncProtocol.V2,
                complete = true
            )
        }
    }

    @Serializable
    private data class AddonEntryDto(
        val url: String,
        val name: String? = null,
        val enabled: Boolean = true,
        @SerialName("sort_order") val sortOrder: Int = 0
    )

    @Serializable
    private data class AddonPushResponseDto(
        val conflict: Boolean = false,
        val snapshot: AddonSnapshotDto? = null
    )
}
