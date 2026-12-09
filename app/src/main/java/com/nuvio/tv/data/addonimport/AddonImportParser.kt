package com.nuvio.tv.data.addonimport

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * One row the importer will act on. A candidate with a null [url] never reaches the network: its
 * [problem] is shown next to the line the user supplied, so the other rows still proceed.
 */
data class AddonImportCandidate(
    val raw: String,
    val url: String? = null,
    val problem: String? = null
)

data class AddonImportParseResult(
    val candidates: List<AddonImportCandidate> = emptyList(),
    val skippedBlankLines: Int = 0,
    val skippedDuplicates: Int = 0,
    val fatalError: String? = null
) {
    val validCount: Int get() = candidates.count { it.url != null }
}

/**
 * Reads the three import inputs: a pasted list of add-on URLs, the JSON a Stremio add-on
 * collection link returns, and an exported JSON file. Pure string handling so it is unit-testable;
 * fetching belongs to AddonImportFetcher and installing to the existing add-on repository.
 */
object AddonImportParser {

    const val NO_URLS_ERROR = "No add-on URLs found here."
    const val INVALID_JSON_ERROR = "This file isn't valid JSON."
    const val EMPTY_ERROR = "This is empty."
    const val INVALID_URL_ERROR = "Not an http or https add-on URL."

    private const val MANIFEST_SUFFIX = "/manifest.json"
    private const val MAX_RAW_DESCRIPTION = 120

    /**
     * Same canonical form the add-on repository and preferences store: trimmed, no trailing slash,
     * no /manifest.json suffix, query preserved (configurable add-ons live in the query string).
     * Returns null when the value cannot be an add-on base URL, instead of guessing a scheme.
     */
    fun canonicalUrl(input: String): String? {
        var value = input.trim().trim('"', '\'')
        if (value.isEmpty()) return null
        if (value.startsWith("stremio://", ignoreCase = true)) {
            value = "https://" + value.substring("stremio://".length)
        }
        val lower = value.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null

        val hashIndex = value.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) value.substring(0, hashIndex) else value
        val queryStart = withoutFragment.indexOf('?')
        var path = if (queryStart >= 0) withoutFragment.substring(0, queryStart) else withoutFragment
        val query = if (queryStart >= 0) withoutFragment.substring(queryStart) else ""

        if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) {
            path = path.dropLast(MANIFEST_SUFFIX.length)
        }
        path = path.trimEnd('/')

        val schemeEnd = path.indexOf("://")
        if (schemeEnd < 0) return null
        val authorityStart = schemeEnd + 3
        val authorityEnd = path.indexOf('/', authorityStart).let { if (it < 0) path.length else it }
        val authority = path.substring(authorityStart, authorityEnd)
        if (authority.isBlank() || authority.any { it.isWhitespace() }) return null

        return path + query
    }

    fun parseUrlList(text: String): AddonImportParseResult {
        val candidates = mutableListOf<AddonImportCandidate>()
        val seen = mutableSetOf<String>()
        var blankLines = 0
        var duplicates = 0

        text.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                blankLines++
                return@forEach
            }
            if (trimmed.startsWith("//") || trimmed.startsWith("#")) return@forEach

            val canonical = canonicalUrl(trimmed)
            if (canonical == null) {
                candidates += AddonImportCandidate(raw = trimmed, problem = INVALID_URL_ERROR)
                return@forEach
            }
            if (!seen.add(canonical.lowercase())) {
                duplicates++
                return@forEach
            }
            candidates += AddonImportCandidate(raw = trimmed, url = canonical)
        }

        return AddonImportParseResult(
            candidates = candidates,
            skippedBlankLines = blankLines,
            skippedDuplicates = duplicates
        )
    }

    /**
     * A Stremio collection payload is `{"addons":[{"transportUrl": "...", "transportName":"http"}]}`;
     * depending on where it was exported from, entries are plain URL strings or objects with a
     * `url` / `manifestUrl` / `manifest` / `baseUrl` string instead. All of those are accepted, and
     * so is a bare JSON array of the same values.
     */
    fun parseCollectionJson(text: String): AddonImportParseResult {
        val trimmed = text.trim().trimStart('\uFEFF')
        if (trimmed.isEmpty()) return AddonImportParseResult(fatalError = EMPTY_ERROR)

        val root = try {
            JsonParser.parseString(trimmed)
        } catch (_: Exception) {
            return AddonImportParseResult(fatalError = INVALID_JSON_ERROR)
        } ?: return AddonImportParseResult(fatalError = NO_URLS_ERROR)

        val rawCandidates = mutableListOf<AddonImportCandidate>()
        val foundContainer = when {
            root.isJsonArray -> {
                collectFromArray(root.asJsonArray, rawCandidates)
                true
            }
            root.isJsonObject -> collectFromObject(root.asJsonObject, rawCandidates)
            else -> false
        }
        if (!foundContainer || rawCandidates.isEmpty()) {
            return AddonImportParseResult(fatalError = NO_URLS_ERROR)
        }

        val candidates = mutableListOf<AddonImportCandidate>()
        val seen = mutableSetOf<String>()
        var duplicates = 0
        rawCandidates.forEach { candidate ->
            val url = candidate.url
            if (url == null) {
                candidates += candidate
                return@forEach
            }
            if (!seen.add(url.lowercase())) {
                duplicates++
                return@forEach
            }
            candidates += candidate
        }

        return AddonImportParseResult(candidates = candidates, skippedDuplicates = duplicates)
    }

    /** A picked file: JSON is read as a collection, anything else as the pasted-list format. */
    fun parseFile(text: String): AddonImportParseResult {
        val trimmed = text.trim().trimStart('\uFEFF')
        if (trimmed.isEmpty()) return AddonImportParseResult(fatalError = EMPTY_ERROR)
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseCollectionJson(trimmed)
        } else {
            val parsed = parseUrlList(trimmed)
            if (parsed.candidates.isEmpty()) {
                AddonImportParseResult(fatalError = NO_URLS_ERROR)
            } else {
                parsed
            }
        }
    }

    private fun collectFromObject(obj: JsonObject, out: MutableList<AddonImportCandidate>): Boolean {
        val container = obj.get("addons") ?: obj.get("urls") ?: obj.get("addonUrls")
        if (container != null) {
            return when {
                container.isJsonArray -> {
                    collectFromArray(container.asJsonArray, out)
                    true
                }
                container.isJsonObject -> {
                    // Some exports key the collection by URL instead of listing entries.
                    val values = JsonArray()
                    container.asJsonObject.entrySet().forEach { values.add(it.value) }
                    collectFromArray(values, out)
                    true
                }
                else -> false
            }
        }

        val single = extractUrl(obj)
        if (single != null) out += AddonImportCandidate(raw = single, url = canonicalUrl(single))
        return single != null
    }

    private fun collectFromArray(array: JsonArray, out: MutableList<AddonImportCandidate>) {
        array.forEach { element ->
            when {
                element.isJsonPrimitive -> {
                    val raw = element.asString
                    val canonical = canonicalUrl(raw)
                    out += AddonImportCandidate(
                        raw = raw,
                        url = canonical,
                        problem = if (canonical == null) INVALID_URL_ERROR else null
                    )
                }
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    val raw = extractUrl(obj)
                    if (raw == null) {
                        out += AddonImportCandidate(
                            raw = abbreviate(element),
                            problem = "This entry has no add-on URL."
                        )
                    } else {
                        val canonical = canonicalUrl(raw)
                        out += AddonImportCandidate(
                            raw = raw,
                            url = canonical,
                            problem = if (canonical == null) INVALID_URL_ERROR else null
                        )
                    }
                }
                else -> out += AddonImportCandidate(
                    raw = abbreviate(element),
                    problem = "This entry has no add-on URL."
                )
            }
        }
    }

    private fun extractUrl(obj: JsonObject): String? {
        for (key in listOf("transportUrl", "url", "manifestUrl", "manifest", "baseUrl")) {
            val value = obj.get(key)
            if (value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                val text = value.asString.trim()
                if (text.isNotEmpty()) return text
            }
        }
        return null
    }

    private fun abbreviate(element: JsonElement): String {
        val text = element.toString()
        return if (text.length > MAX_RAW_DESCRIPTION) {
            text.take(MAX_RAW_DESCRIPTION) + "…"
        } else {
            text
        }
    }
}
