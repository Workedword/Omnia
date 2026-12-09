package com.nuvio.tv.livetv.backup

import org.json.JSONArray
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A whole Live TV setup saved to a file: [LiveTvPreferences.exportForSync]'s JSON inside a small
 * envelope, optionally AES-GCM encrypted with a key derived from a passphrase.
 *
 * There is no second serialisation of the setup itself: the payload is exactly what Drive sync
 * reads and applies, so a backup and a synced copy can be restored by the same code.
 */
object LiveTvBackupFormat {
    const val FORMAT = "nuvio-livetv-backup"
    const val VERSION = 1

    private const val CIPHER_NAME = "AES-256-GCM"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_SHA256 = "PBKDF2WithHmacSHA256"
    private const val KDF_SHA1 = "PBKDF2WithHmacSHA1"
    private const val ITERATIONS = 210_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val PROFILE_SUFFIX = Regex("""_p\d+$""")

    /** What a file holds, for the "here's what this backup contains" preview. */
    data class Summary(
        val playlists: Int = 0,
        val epgSources: Int = 0,
        val addonChannels: Int = 0,
        val groups: Int = 0,
        val favourites: Int = 0,
        val reminders: Int = 0,
        val profiles: Int = 1
    )

    enum class Reason {
        /** Not one of ours (or not JSON at all). */
        NOT_A_BACKUP,
        /** A newer format than this app understands. */
        UNSUPPORTED_VERSION,
        /** A backup with nothing in it. */
        EMPTY,
        /** The passphrase is wrong (GCM authentication failed). */
        WRONG_PASSPHRASE,
        /** Damaged, truncated or edited after it was saved. */
        CORRUPT
    }

    sealed interface Decoded {
        data class Ok(val payload: JSONObject, val createdAt: Long, val encrypted: Boolean) : Decoded
        data class NeedsPassphrase(val createdAt: Long) : Decoded
        data class Invalid(val reason: Reason) : Decoded
    }

    /** The name used for a new backup file: obvious, dated, and never containing a passphrase. */
    fun defaultFileName(now: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(now))
        return "Nuvio Live TV backup $stamp.json"
    }

    /**
     * Wraps [payload] in the backup envelope. A [passphrase] that isn't blank encrypts the payload;
     * without one the file is plain JSON and does contain the provider logins.
     */
    fun encode(payload: JSONObject, passphrase: String?, createdAt: Long = System.currentTimeMillis()): String {
        require(payload.length() > 0) { "a backup needs at least one setting" }
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("createdAt", createdAt)
        if (passphrase.isNullOrEmpty()) {
            root.put("encrypted", false)
            root.put("payload", payload)
            return root.toString(2)
        }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val kdf = availableKdf()
        val key = deriveKey(passphrase, salt, ITERATIONS, kdf)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(additionalData(createdAt))
        val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        return root
            .put("encrypted", true)
            .put("cipher", CIPHER_NAME)
            .put("kdf", kdf)
            .put("iterations", ITERATIONS)
            .put("salt", hex(salt))
            .put("iv", hex(iv))
            .put("data", hex(encrypted))
            .toString(2)
    }

    /**
     * Reads a backup file. Never throws: a corrupt or foreign file comes back as [Decoded.Invalid],
     * an encrypted one as [Decoded.NeedsPassphrase] until a passphrase is given.
     *
     * Also accepts a Google Drive copy (its setup under "data") and a bare setup object, so a
     * file saved before this feature existed still restores.
     */
    fun decode(text: String?, passphrase: String? = null): Decoded {
        val clean = text?.trim()?.removePrefix("\uFEFF")
        if (clean.isNullOrEmpty()) return Decoded.Invalid(Reason.NOT_A_BACKUP)
        val root = runCatching { JSONObject(clean) }.getOrNull()
            ?: return Decoded.Invalid(Reason.NOT_A_BACKUP)

        if (root.optString("format") == FORMAT) {
            val version = root.optInt("version", 0)
            if (version < 1 || version > VERSION) return Decoded.Invalid(Reason.UNSUPPORTED_VERSION)
            val createdAt = root.optLong("createdAt", 0L)
            if (!root.optBoolean("encrypted", false)) {
                val payload = root.optJSONObject("payload") ?: return Decoded.Invalid(Reason.CORRUPT)
                if (payload.length() == 0) return Decoded.Invalid(Reason.EMPTY)
                return Decoded.Ok(payload, createdAt, encrypted = false)
            }
            return decrypt(root, createdAt, passphrase)
        }

        // A Google Drive copy, or a setup object saved without the envelope.
        val data = root.optJSONObject("data")
            ?: root.takeIf { looksLikeSetup(it) }
            ?: return Decoded.Invalid(Reason.NOT_A_BACKUP)
        if (data.length() == 0) return Decoded.Invalid(Reason.EMPTY)
        return Decoded.Ok(data, root.optLong("savedAt", 0L), encrypted = false)
    }

    private fun decrypt(root: JSONObject, createdAt: Long, passphrase: String?): Decoded {
        val salt = unhex(root.optString("salt")) ?: return Decoded.Invalid(Reason.CORRUPT)
        val iv = unhex(root.optString("iv")) ?: return Decoded.Invalid(Reason.CORRUPT)
        val data = unhex(root.optString("data")) ?: return Decoded.Invalid(Reason.CORRUPT)
        val iterations = root.optInt("iterations", 0)
        val kdf = root.optString("kdf")
        if (salt.size != SALT_BYTES || iv.size != IV_BYTES || data.size <= TAG_BITS / 8 ||
            iterations !in 10_000..2_000_000 || (kdf != KDF_SHA256 && kdf != KDF_SHA1)
        ) {
            return Decoded.Invalid(Reason.CORRUPT)
        }
        if (passphrase.isNullOrEmpty()) return Decoded.NeedsPassphrase(createdAt)
        return try {
            val key = deriveKey(passphrase, salt, iterations, kdf)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            cipher.updateAAD(additionalData(createdAt))
            val plain = cipher.doFinal(data)
            val payload = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
                ?: return Decoded.Invalid(Reason.CORRUPT)
            if (payload.length() == 0) return Decoded.Invalid(Reason.EMPTY)
            Decoded.Ok(payload, createdAt, encrypted = true)
        } catch (e: GeneralSecurityException) {
            // AES-GCM cannot tell a wrong key from edited bytes; both leave the file unusable.
            Decoded.Invalid(Reason.WRONG_PASSPHRASE)
        } catch (e: RuntimeException) {
            Decoded.Invalid(Reason.CORRUPT)
        }
    }

    /** Playlists, guides, groups, favourites and reminders in [payload], for the pre-apply preview. */
    fun summary(payload: JSONObject): Summary {
        var playlists = 0
        var epgs = 0
        var addons = 0
        var favourites = 0
        var reminders = 0
        var profiles = 1
        val groupIds = HashSet<String>()

        payload.keys().forEach { name ->
            val entry = payload.optJSONObject(name) ?: return@forEach
            val base = name.replace(PROFILE_SUFFIX, "")
            val raw = entry.optString("v")
            if (name != base) profiles = maxOf(profiles, name.substringAfterLast("_p").toIntOrNull() ?: 1)
            when (base) {
                "playlists" -> playlists += arrayLength(raw)
                "epg_sources" -> epgs += arrayLength(raw)
                "addon_channels" -> addons += arrayLength(raw)
                "favorites" -> favourites += arrayLength(raw)
                "reminders" -> reminders += arrayLength(raw)
                "custom_groups" -> arrayObjects(raw).forEach { groupIds += "custom:" + it.optString("id") }
                "group_names" -> objectKeys(raw).forEach { groupIds += it }
                "group_order" -> strings(raw).forEach { groupIds += it }
                "hidden_groups" -> strings(raw).forEach { groupIds += it }
            }
        }
        return Summary(
            playlists = playlists,
            epgSources = epgs,
            addonChannels = addons,
            groups = groupIds.count { it.isNotBlank() },
            favourites = favourites,
            reminders = reminders,
            profiles = profiles
        )
    }

    /**
     * [imported] added on top of [local], never replacing a value this TV already has: sources are
     * joined by id, favourites/hidden channels/reminders/groups are combined, and a setting that
     * exists locally keeps its value. Restoring what this TV already has changes nothing.
     */
    fun merge(local: JSONObject, imported: JSONObject): JSONObject {
        val out = JSONObject(local.toString())
        imported.keys().forEach { name ->
            val incoming = imported.optJSONObject(name) ?: return@forEach
            val existing = out.optJSONObject(name)
            if (existing == null) {
                out.put(name, JSONObject(incoming.toString()))
                return@forEach
            }
            val merged = mergeEntry(name, existing, incoming) ?: return@forEach
            out.put(name, merged)
        }
        return out
    }

    private fun mergeEntry(name: String, local: JSONObject, imported: JSONObject): JSONObject? {
        if (local.optString("t") != imported.optString("t")) return null
        val base = name.replace(PROFILE_SUFFIX, "")
        val out = JSONObject(local.toString())
        when (local.optString("t")) {
            "s" -> out.put("v", JSONArray(unionStrings(strings(local.optString("v")), strings(imported.optString("v")))))
            "str" -> out.put("v", mergeStringValue(base, local.optString("v"), imported.optString("v")))
            // Booleans, ints and longs: this TV's value wins.
            else -> return null
        }
        return out
    }

    private fun mergeStringValue(base: String, localRaw: String, importedRaw: String): String {
        if (localRaw.isBlank()) return importedRaw
        if (importedRaw.isBlank()) return localRaw
        return when (base) {
            "playlists", "epg_sources", "addon_channels" -> mergeSourcesById(localRaw, importedRaw)
            "favorites" -> JSONArray(unionStrings(strings(localRaw), strings(importedRaw))).toString()
            "reminders" -> mergeArrayBy(localRaw, importedRaw) { it.optString("k") + "\u0000" + it.optLong("s") }
            "custom_groups" -> mergeCustomGroups(localRaw, importedRaw)
            "channel_order", "group_order", "vod_group_order", "launcher_rows" ->
                JSONArray(unionStrings(strings(localRaw), strings(importedRaw))).toString()
            "channel_names", "channel_logos", "channel_numbers", "group_names", "epg_overrides",
            "picture_shapes", "vod_sorts", "vod_group_names", "channel_copies" ->
                mergeMap(localRaw, importedRaw)
            // Anything else (settings, parental state, On Demand choices): keep this TV's value.
            else -> localRaw
        }
    }

    /** Playlists/guides/addons: this TV's copy of an id stays as it is; new ids are added. */
    private fun mergeSourcesById(localRaw: String, importedRaw: String): String {
        val local = arrayObjects(localRaw)
        val known = local.mapNotNullTo(HashSet()) { it.optString("id").ifBlank { null } }
        val out = JSONArray()
        local.forEach { out.put(it) }
        arrayObjects(importedRaw).forEach { if (it.optString("id") !in known) out.put(it) }
        return out.toString()
    }

    private fun mergeArrayBy(localRaw: String, importedRaw: String, key: (JSONObject) -> String): String {
        val local = arrayObjects(localRaw)
        val known = local.mapTo(HashSet(), key)
        val out = JSONArray()
        local.forEach { out.put(it) }
        arrayObjects(importedRaw).forEach { if (key(it) !in known) out.put(it) }
        return out.toString()
    }

    private fun mergeCustomGroups(localRaw: String, importedRaw: String): String {
        val local = arrayObjects(localRaw)
        val byId = local.associateByTo(LinkedHashMap()) { it.optString("id") }
        arrayObjects(importedRaw).forEach { incoming ->
            val id = incoming.optString("id")
            val mine = byId[id]
            if (mine == null) {
                byId[id] = incoming
            } else {
                // Same group on both sides: keep this TV's name, add the channels it doesn't have.
                val keys = unionStrings(
                    strings(mine.optJSONArray("keys")?.toString().orEmpty()),
                    strings(incoming.optJSONArray("keys")?.toString().orEmpty())
                )
                byId[id] = JSONObject(mine.toString()).put("keys", JSONArray(keys))
            }
        }
        val out = JSONArray()
        byId.values.forEach { out.put(it) }
        return out.toString()
    }

    /** String→string maps (names, logos, EPG assignments): this TV's entries win, missing ones come in. */
    private fun mergeMap(localRaw: String, importedRaw: String): String {
        val local = runCatching { JSONObject(localRaw) }.getOrNull() ?: return localRaw
        val imported = runCatching { JSONObject(importedRaw) }.getOrNull() ?: return localRaw
        val out = JSONObject(local.toString())
        imported.keys().forEach { k -> if (!out.has(k)) out.put(k, imported.opt(k)) }
        return out.toString()
    }

    private fun unionStrings(first: List<String>, second: List<String>): List<String> =
        (first + second.filter { it !in first }).distinct()

    private fun looksLikeSetup(root: JSONObject): Boolean =
        root.keys().asSequence().any { key ->
            root.optJSONObject(key)?.optString("t") in setOf("b", "i", "l", "s", "str")
        }

    private fun arrayLength(raw: String): Int =
        runCatching { JSONArray(raw).length() }.getOrDefault(0)

    private fun arrayObjects(raw: String): List<JSONObject> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun objectKeys(raw: String): List<String> = runCatching {
        val obj = JSONObject(raw)
        obj.keys().asSequence().toList()
    }.getOrDefault(emptyList())

    private fun strings(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifBlank { null } }
        }.getOrDefault(emptyList())
    }

    private fun availableKdf(): String {
        val sha256 = runCatching { SecretKeyFactory.getInstance(KDF_SHA256) }.isSuccess
        return if (sha256) KDF_SHA256 else KDF_SHA1
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int, kdf: String): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(kdf).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun additionalData(createdAt: Long): ByteArray =
        "$FORMAT|$VERSION|$createdAt".toByteArray(Charsets.UTF_8)

    private fun hex(bytes: ByteArray): String {
        val chars = "0123456789abcdef"
        val out = StringBuilder(bytes.size * 2)
        bytes.forEach { b ->
            val v = b.toInt() and 0xFF
            out.append(chars[v ushr 4]).append(chars[v and 0x0F])
        }
        return out.toString()
    }

    private fun unhex(text: String): ByteArray? {
        if (text.isEmpty() || text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(text[i * 2], 16)
            val lo = Character.digit(text[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
