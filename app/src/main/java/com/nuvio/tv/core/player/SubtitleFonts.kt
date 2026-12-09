package com.nuvio.tv.core.player

import android.content.Context
import android.graphics.Typeface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * One uploaded font family. A family starts as the single file the user picks and grows when the
 * regular, italic, bold or bold-italic files of the same family are uploaded too, so the renderer
 * can use the real italic face instead of a synthetic slant.
 *
 * [id] is the family id the subtitle style stores. Older indexes have no [faces]; that file is
 * migrated to a single regular face with the same id.
 */
@Serializable
data class SubtitleFont(
    val id: String,
    val name: String,
    val familyKey: String = "",
    val faces: List<SubtitleFontFace> = emptyList()
) {
    fun normalizedFaces(): List<SubtitleFontFace> =
        (faces.ifEmpty { listOf(SubtitleFontFace(id)) })
            .map { it.copy(style = SubtitleFonts.normalizeStyle(it.style)) }
            .filter { SubtitleFonts.isCustom(it.id) }
            .distinctBy { it.style }
}

@Serializable
data class SubtitleFontFace(val id: String, val style: String = SubtitleFonts.STYLE_REGULAR)

/** Face ids for one family; the renderer maps these to a Compose FontFamily. */
internal data class SubtitleFontFaces(
    val regularFaceId: String? = null,
    val italicFaceId: String? = null,
    val boldFaceId: String? = null,
    val boldItalicFaceId: String? = null,
) {
    val isEmpty: Boolean get() = regularFaceId == null && italicFaceId == null &&
        boldFaceId == null && boldItalicFaceId == null
}

/** A font file and the Compose weight/style it must be registered under. */
internal data class SubtitleFontSlot(val faceId: String, val weight: Int, val italic: Boolean)

internal fun SubtitleFontFaces.slots(): List<SubtitleFontSlot> {
    val slots = mutableListOf<SubtitleFontSlot>()
    if (regularFaceId != null) slots += SubtitleFontSlot(regularFaceId, 400, false)
    // A family with only an italic/bold face still has to provide the regular slot, otherwise
    // Compose falls back to the default family and the uploaded font disappears.
    if (regularFaceId == null) {
        val fallback = italicFaceId ?: boldItalicFaceId ?: boldFaceId ?: return emptyList()
        slots += SubtitleFontSlot(fallback, 400, false)
        if (fallback == italicFaceId) slots += SubtitleFontSlot(fallback, 400, true)
    }
    if (italicFaceId != null) slots += SubtitleFontSlot(italicFaceId, 400, true)
    if (boldFaceId != null) slots += SubtitleFontSlot(boldFaceId, 700, false)
    if (boldItalicFaceId != null) slots += SubtitleFontSlot(boldItalicFaceId, 700, true)
    return slots.distinctBy { it.weight to it.italic }
}

/**
 * The result of placing one uploaded face into the index. [fonts] is the complete updated list,
 * [entry] the family the user should select, and [replacedFaceId] an older file of the same style
 * that must be deleted only after the new file loaded successfully.
 */
internal data class SubtitleFontImportPlan(
    val fonts: List<SubtitleFont>,
    val entry: SubtitleFont,
    val faceId: String,
    val replacedFaceId: String? = null,
)

/**
 * Groups a face by its real family name instead of by upload order. Uploading the italic file
 * first and the regular one later still yields one selectable family, and importing the same
 * style twice replaces that face rather than listing the family twice.
 */
internal fun planSubtitleFontImport(
    current: List<SubtitleFont>,
    descriptor: SubtitleFontFaceDescriptor,
    newFaceId: String,
): SubtitleFontImportPlan {
    val existing = current.firstOrNull { it.familyKey == descriptor.familyKey && it.familyKey.isNotBlank() }
        ?: current.firstOrNull { SubtitleFonts.familyKey(it.name) == descriptor.familyKey }

    if (existing == null) {
        val entry = SubtitleFont(
            id = newFaceId,
            name = descriptor.familyName,
            familyKey = descriptor.familyKey,
            faces = listOf(SubtitleFontFace(newFaceId, descriptor.style)),
        )
        return SubtitleFontImportPlan(current + entry, entry, newFaceId)
    }

    val faces = existing.normalizedFaces()
    val previous = faces.firstOrNull { it.style == descriptor.style }
    val updatedFaces = faces
        .filterNot { it.style == descriptor.style }
        .plus(SubtitleFontFace(newFaceId, descriptor.style))
    val entry = existing.copy(
        name = descriptor.familyName.ifBlank { existing.name },
        familyKey = descriptor.familyKey.ifBlank { existing.familyKey },
        faces = updatedFaces,
    )
    return SubtitleFontImportPlan(
        fonts = current.map { if (it.id == existing.id) entry else it },
        entry = entry,
        faceId = newFaceId,
        replacedFaceId = previous?.id?.takeIf { it != newFaceId },
    )
}

/** What a font file says about itself: family, style, and how to group it with its siblings. */
internal data class SubtitleFontFaceDescriptor(
    val familyName: String,
    val style: String,
    val familyKey: String,
)

internal fun describeSubtitleFontFace(fileName: String, bytes: ByteArray): SubtitleFontFaceDescriptor {
    val stem = fileName.substringBeforeLast('.').trim()
    val names = runCatching { readFontNameRecords(bytes) }.getOrDefault(emptyList())
    val family = names.preferred(16)
        ?: names.preferred(1)
        ?: stemWithoutStyleSuffix(stem)
    val subfamily = names.preferred(17) ?: names.preferred(2) ?: ""
    val weightClass = runCatching { readFontWeightClass(bytes) }.getOrNull()
    val flags = runCatching { readFontStyleFlags(bytes) }.getOrDefault(FontStyleFlags())
    val style = SubtitleFonts.styleFor(
        weightClass = weightClass,
        italicFlag = flags.italic,
        boldFlag = flags.bold,
        subfamily = subfamily.ifBlank { stem },
    )
    val displayName = family.trim().replace(Regex("\\s+"), " ").ifBlank { stemWithoutStyleSuffix(stem) }
    return SubtitleFontFaceDescriptor(
        familyName = displayName.ifBlank { fileName },
        style = style,
        familyKey = SubtitleFonts.familyKey(displayName.ifBlank { stem }),
    )
}

object SubtitleFonts {
    const val DEFAULT = "default"
    const val SERIF = "serif"
    const val MONO = "mono"
    const val MAX_BYTES = 10 * 1024 * 1024
    const val STYLE_REGULAR = "regular"
    const val STYLE_ITALIC = "italic"
    const val STYLE_BOLD = "bold"
    const val STYLE_BOLD_ITALIC = "bold-italic"
    val builtIn = listOf(DEFAULT, SERIF, MONO)
    private val customId = Regex("custom-[a-f0-9-]{36}")

    fun isCustom(id: String): Boolean = customId.matches(id)

    internal fun normalizeStyle(style: String): String = when (style.lowercase()) {
        STYLE_ITALIC -> STYLE_ITALIC
        STYLE_BOLD -> STYLE_BOLD
        STYLE_BOLD_ITALIC -> STYLE_BOLD_ITALIC
        else -> STYLE_REGULAR
    }

    internal fun styleFor(
        weightClass: Int?,
        italicFlag: Boolean,
        boldFlag: Boolean,
        subfamily: String,
    ): String {
        val sub = subfamily.lowercase()
        val italic = italicFlag || "italic" in sub || "oblique" in sub
        val bold = boldFlag || "bold" in sub || (weightClass ?: 400) >= 600
        return when {
            italic && bold -> STYLE_BOLD_ITALIC
            italic -> STYLE_ITALIC
            bold -> STYLE_BOLD
            else -> STYLE_REGULAR
        }
    }

    internal fun familyKey(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }
}

class SubtitleFontStore private constructor(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val typefaces = ConcurrentHashMap<String, Typeface>()
    private val mutableFonts = MutableStateFlow(readIndex())
    val fonts: StateFlow<List<SubtitleFont>> = mutableFonts.asStateFlow()

    fun cachedTypeface(id: String): Typeface? = when (id) {
        SubtitleFonts.SERIF -> Typeface.SERIF
        SubtitleFonts.MONO -> Typeface.MONOSPACE
        else -> regularFaceId(id)?.let { typefaces[it] }
    }

    fun typeface(id: String): Typeface? {
        cachedTypeface(id)?.let { return it }
        val faceId = regularFaceId(id) ?: return null
        return load(faceId)
    }

    internal fun faces(id: String): SubtitleFontFaces {
        val entry = mutableFonts.value.firstOrNull { it.id == id } ?: return SubtitleFontFaces()
        val faces = entry.normalizedFaces()
        fun face(style: String) = faces.firstOrNull { it.style == style }?.id
            ?.takeIf { file(it).isFile }
        return SubtitleFontFaces(
            regularFaceId = face(SubtitleFonts.STYLE_REGULAR),
            italicFaceId = face(SubtitleFonts.STYLE_ITALIC),
            boldFaceId = face(SubtitleFonts.STYLE_BOLD),
            boldItalicFaceId = face(SubtitleFonts.STYLE_BOLD_ITALIC),
        )
    }

    internal fun fontFile(faceId: String): File? =
        if (SubtitleFonts.isCustom(faceId)) file(faceId).takeIf { it.isFile } else null

    @Synchronized
    fun import(fileName: String, bytes: ByteArray): SubtitleFont {
        require(isSupportedSubtitleFont(fileName, bytes))
        val current = mutableFonts.value
        current.firstOrNull { entry ->
            entry.normalizedFaces().any { face ->
                file(face.id).takeIf { it.isFile }?.let { it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes) } == true
            }
        }?.let { return it }

        val descriptor = describeSubtitleFontFace(fileName, bytes)
        val plan = planSubtitleFontImport(
            current = current,
            descriptor = descriptor,
            newFaceId = "custom-${UUID.randomUUID()}",
        )
        val faceFile = file(plan.faceId)
        val replaced = plan.replacedFaceId?.let { file(it) }
        try {
            // write() renames a temporary file, so a failed copy never truncates an existing face.
            write(faceFile, bytes)
            requireNotNull(load(plan.faceId))
            writeIndex(plan.fonts)
        } catch (error: Exception) {
            typefaces.remove(plan.faceId)
            faceFile.delete()
            throw error
        }
        replaced?.delete()
        mutableFonts.value = plan.fonts
        return plan.entry
    }

    @Synchronized
    fun remove(id: String) {
        val entry = mutableFonts.value.firstOrNull { it.id == id }
        val remaining = mutableFonts.value.filterNot { it.id == id }
        writeIndex(remaining)
        entry?.normalizedFaces()?.forEach { face ->
            typefaces.remove(face.id)
            file(face.id).delete()
        }
        typefaces.remove(id)
        file(id).delete()
        mutableFonts.value = remaining
    }

    private fun regularFaceId(id: String): String? {
        val entry = mutableFonts.value.firstOrNull { it.id == id } ?: return null
        val faces = entry.normalizedFaces()
        return (faces.firstOrNull { it.style == SubtitleFonts.STYLE_REGULAR }
            ?: faces.firstOrNull())?.id
    }

    private fun load(faceId: String): Typeface? = file(faceId).takeIf { it.isFile }
        ?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
        ?.also { typefaces[faceId] = it }

    private fun readIndex(): List<SubtitleFont> = runCatching {
        json.decodeFromString<List<SubtitleFont>>(indexFile().readText())
            .mapNotNull { font ->
                val faces = font.normalizedFaces().filter { file(it.id).isFile }
                if (faces.isEmpty()) {
                    null
                } else {
                    font.copy(
                        familyKey = font.familyKey.ifBlank { SubtitleFonts.familyKey(font.name) },
                        faces = faces,
                    )
                }
            }
    }.getOrDefault(emptyList())

    private fun writeIndex(fonts: List<SubtitleFont>) {
        write(indexFile(), json.encodeToString(fonts).encodeToByteArray())
    }

    private fun write(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val temporary = File(target.path + ".tmp")
        temporary.writeBytes(bytes)
        check(temporary.renameTo(target))
    }

    private fun indexFile() = File(dir, "fonts.json")

    private fun file(id: String): File {
        require(SubtitleFonts.isCustom(id))
        return File(dir, id)
    }

    companion object {
        @Volatile
        private var instance: SubtitleFontStore? = null

        fun get(context: Context): SubtitleFontStore = instance ?: synchronized(this) {
            instance ?: SubtitleFontStore(File(context.applicationContext.filesDir, "subtitle-fonts"))
                .also { instance = it }
        }
    }
}

fun isSupportedSubtitleFont(fileName: String, bytes: ByteArray): Boolean {
    if (fileName.substringAfterLast('.', "").lowercase() !in setOf("ttf", "otf")) return false
    if (bytes.size !in 12..SubtitleFonts.MAX_BYTES) return false
    val signature = bytes.take(4).map { it.toInt() and 255 }
    if (signature != listOf(0, 1, 0, 0) && bytes.decodeToString(0, 4) != "OTTO") return false
    fun uint16(offset: Int) = ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    fun uint32(offset: Int): Long = (0..3).fold(0L) { value, i -> (value shl 8) or (bytes[offset + i].toLong() and 255) }
    val tables = uint16(4)
    if (tables == 0 || 12L + tables * 16L > bytes.size) return false
    return (0 until tables).all { index ->
        val offset = 12 + index * 16
        val start = uint32(offset + 8)
        val length = uint32(offset + 12)
        start <= bytes.size && length <= bytes.size - start
    }
}

private class SfntTable(val offset: Int, val length: Int)
private class FontStyleFlags(val italic: Boolean = false, val bold: Boolean = false)
private data class FontNameRecord(val nameId: Int, val platformId: Int, val languageId: Int, val value: String)

private val fontNamePreference = compareByDescending<FontNameRecord> { it.platformId == 3 }
    .thenByDescending { it.languageId == 0x409 }
    .thenByDescending { it.platformId == 0 }

private fun List<FontNameRecord>.preferred(nameId: Int): String? =
    filter { it.nameId == nameId && it.value.isNotBlank() }
        .minWithOrNull(fontNamePreference)
        ?.value

private fun readFontNameRecords(bytes: ByteArray): List<FontNameRecord> {
    val table = readSfntTable(bytes, "name") ?: return emptyList()
    val base = table.offset
    if (base + 6 > bytes.size) return emptyList()
    val count = readUInt16(bytes, base + 2) ?: return emptyList()
    val stringOffset = readUInt16(bytes, base + 4) ?: return emptyList()
    return buildList {
        for (index in 0 until count) {
            val record = base + 6 + index * 12
            if (record + 12 > bytes.size) break
            val platformId = readUInt16(bytes, record) ?: continue
            val encodingId = readUInt16(bytes, record + 2) ?: continue
            val languageId = readUInt16(bytes, record + 4) ?: continue
            val nameId = readUInt16(bytes, record + 6) ?: continue
            val length = readUInt16(bytes, record + 8) ?: continue
            val offset = readUInt16(bytes, record + 10) ?: continue
            val start = base + stringOffset + offset
            if (start < 0 || length <= 0 || start + length > bytes.size) continue
            val value = runCatching { decodeFontName(bytes, start, length, platformId, encodingId) }
                .getOrNull()
                ?.trim('\u0000', ' ')
                .orEmpty()
            if (value.isNotBlank()) add(FontNameRecord(nameId, platformId, languageId, value))
        }
    }
}

private fun decodeFontName(
    bytes: ByteArray,
    start: Int,
    length: Int,
    platformId: Int,
    encodingId: Int,
): String {
    val evenLength = length - (length % 2)
    return when {
        platformId == 3 && encodingId == 0 -> String(bytes, start, evenLength, Charsets.UTF_16BE)
        platformId == 3 -> String(bytes, start, evenLength, Charsets.UTF_16BE)
        platformId == 0 -> String(bytes, start, evenLength, Charsets.UTF_16BE)
        else -> String(bytes, start, length, Charsets.ISO_8859_1)
    }
}

private fun readFontWeightClass(bytes: ByteArray): Int? {
    val table = readSfntTable(bytes, "OS/2") ?: return null
    if (table.offset + 6 > bytes.size) return null
    return readUInt16(bytes, table.offset + 4)
}

private fun readFontStyleFlags(bytes: ByteArray): FontStyleFlags {
    var italic = false
    var bold = false
    readSfntTable(bytes, "OS/2")?.let { table ->
        readUInt16(bytes, table.offset + 62)?.let { selection ->
            italic = (selection and 0x01) != 0 || (selection and 0x200) != 0
            bold = (selection and 0x20) != 0
        }
    }
    readSfntTable(bytes, "head")?.let { table ->
        readUInt16(bytes, table.offset + 44)?.let { macStyle ->
            italic = italic || (macStyle and 0x02) != 0
            bold = bold || (macStyle and 0x01) != 0
        }
    }
    return FontStyleFlags(italic = italic, bold = bold)
}

private fun readSfntTable(bytes: ByteArray, tag: String): SfntTable? {
    if (bytes.size < 12) return null
    val tables = readUInt16(bytes, 4) ?: return null
    for (index in 0 until tables) {
        val record = 12 + index * 16
        if (record + 16 > bytes.size) return null
        val recordTag = String(bytes, record, 4, Charsets.ISO_8859_1)
        if (recordTag != tag) continue
        val offset = readUInt32(bytes, record + 8) ?: return null
        val length = readUInt32(bytes, record + 12) ?: return null
        if (offset < 0 || length < 0 || offset + length > bytes.size) return null
        return SfntTable(offset, length)
    }
    return null
}

private fun readUInt16(bytes: ByteArray, offset: Int): Int? {
    if (offset < 0 || offset + 2 > bytes.size) return null
    return ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
}

private fun readUInt32(bytes: ByteArray, offset: Int): Int? {
    if (offset < 0 || offset + 4 > bytes.size) return null
    var value = 0L
    for (index in 0..3) value = (value shl 8) or (bytes[offset + index].toLong() and 255)
    if (value > Int.MAX_VALUE) return null
    return value.toInt()
}

private fun stemWithoutStyleSuffix(stem: String): String {
    val cleaned = stem.replace(
        Regex("(?i)(?:[\\s._-]*(bold|italic|oblique|regular|medium|semibold|demibold|light|black|heavy))+$"),
        ""
    ).trim()
    return cleaned.ifBlank { stem }
}
