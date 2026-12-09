package com.nuvio.tv.core.debrid

import com.nuvio.tv.core.player.FilenameEpisodeMatcher
import com.nuvio.tv.domain.model.StreamClientResolve

internal fun <T> selectDebridFile(
    files: List<T>,
    resolve: StreamClientResolve,
    season: Int?,
    episode: Int?,
    path: (T) -> String,
    isPlayable: (T) -> Boolean,
    size: (T) -> Long,
): T? {
    val playable = files.filter(isPlayable)
    if (playable.isEmpty()) return null

    val names = listOfNotNull(resolve.filename, resolve.stream?.raw?.filename)
        .map { it.normalizedPath() }
        .filter { it.isNotBlank() }
        .distinct()
    for (name in names) {
        val matches = playable.matchingFiles(name, path)
        if (matches.isNotEmpty()) return matches.singleOrNull()
    }

    val targetSeason = season ?: resolve.season
    val targetEpisode = episode ?: resolve.episode
    val episodePattern = buildEpisodePattern(targetSeason, targetEpisode)
    if (episodePattern != null) {
        val matches = playable.filter {
            episodePattern.containsMatchIn(path(it).normalizedPath().substringAfterLast('/'))
        }
        if (matches.isNotEmpty()) return matches.singleOrNull()

        val animeMatches = playable.filter { candidate ->
            val basename = path(candidate).normalizedPath().substringAfterLast('/')
            val (detectedSeason, detectedEp) = FilenameEpisodeMatcher.extractSeasonEpisode(basename) ?: return@filter false
            detectedEp == targetEpisode && (detectedSeason == targetSeason || (detectedSeason == null && targetSeason == 1))
        }
        if (animeMatches.isNotEmpty()) return animeMatches.singleOrNull()
    }

    if (names.isNotEmpty() || episodePattern != null) return null

    resolve.fileIdx?.let { index ->
        return files.getOrNull(index)?.takeIf(isPlayable)
    }

    return playable.maxByOrNull(size)
}

private fun String.normalizedPath(): String = trim().replace('\\', '/').removePrefix("/")

private fun <T> List<T>.matchingFiles(name: String, path: (T) -> String): List<T> {
    for (ignoreCase in listOf(false, true)) {
        val matches = filter {
            val filePath = path(it).normalizedPath()
            filePath.equals(name, ignoreCase = ignoreCase) ||
                (name.contains('/') && filePath.endsWith("/$name", ignoreCase = ignoreCase))
        }
        if (matches.isNotEmpty()) return matches
    }
    val basename = name.substringAfterLast('/')
    for (ignoreCase in listOf(false, true)) {
        val matches = filter {
            path(it).normalizedPath().substringAfterLast('/').equals(basename, ignoreCase = ignoreCase)
        }
        if (matches.isNotEmpty()) return matches
    }
    return emptyList()
}

private fun buildEpisodePattern(season: Int?, episode: Int?): Regex? {
    if (season == null || episode == null) return null
    // 16x9 and 4x3 are common aspect-ratio tokens in file names, so an unbracketed-looking
    // season 16 episode 9 or season 4 episode 3 must not be read from them. The padded season
    // pack form (16x09) is still resolved by the FilenameEpisodeMatcher fallback above.
    val isAspectRatioPair = (season == 16 && episode == 9) || (season == 4 && episode == 3)
    val seasonForms = buildList {
        add("s0*${season}e0*${episode}")
        if (!isAspectRatioPair) add("0*${season}x0*${episode}")
    }
    return Regex(
        "(?<![a-z0-9])(?:${seasonForms.joinToString("|")})(?![0-9])",
        RegexOption.IGNORE_CASE,
    )
}

internal fun String.hasDebridVideoExtension(): Boolean = videoExtensions.any { endsWith(it, ignoreCase = true) }

private val videoExtensions = setOf(
    ".mp4",
    ".mkv",
    ".webm",
    ".avi",
    ".mov",
    ".m4v",
    ".ts",
    ".m2ts",
    ".wmv",
    ".flv",
)
