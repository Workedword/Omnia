package com.nuvio.tv.core.player

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFontFamilyTest {

    @Test
    fun `reads the family and italic style from the font name table`() {
        val regular = describeSubtitleFontFace("GandhiSans-Regular.otf", fontBytes("Gandhi Sans", "Regular"))
        val italic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytes("Gandhi Sans", "Italic"))

        assertEquals("Gandhi Sans", regular.familyName)
        assertEquals(SubtitleFonts.STYLE_REGULAR, regular.style)
        assertEquals(SubtitleFonts.STYLE_ITALIC, italic.style)
        assertEquals(regular.familyKey, italic.familyKey)
    }

    @Test
    fun `reads bold and bold italic from os2 selection flags`() {
        val bold = describeSubtitleFontFace(
            "GandhiSans-Bold.otf",
            fontBytes("Gandhi Sans", "Regular", fsSelection = 0x20)
        )
        val boldItalic = describeSubtitleFontFace(
            "GandhiSans-BoldItalic.otf",
            fontBytes("Gandhi Sans", "Regular", fsSelection = 0x21)
        )

        assertEquals(SubtitleFonts.STYLE_BOLD, bold.style)
        assertEquals(SubtitleFonts.STYLE_BOLD_ITALIC, boldItalic.style)
    }

    @Test
    fun `falls back to the file name when the font has no name table`() {
        val italic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytesWithoutNames())

        assertEquals("GandhiSans", italic.familyName)
        assertEquals(SubtitleFonts.STYLE_ITALIC, italic.style)
        assertEquals("gandhisans", italic.familyKey)
    }

    @Test
    fun `a family uploaded regular first then italic keeps one entry and a real italic face`() {
        val regular = describeSubtitleFontFace("GandhiSans-Regular.otf", fontBytes("Gandhi Sans", "Regular"))
        val italic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytes("Gandhi Sans", "Italic"))

        val first = planSubtitleFontImport(emptyList(), regular, "custom-00000000-0000-0000-0000-000000000001")
        val second = planSubtitleFontImport(first.fonts, italic, "custom-00000000-0000-0000-0000-000000000002")

        assertEquals(1, second.fonts.size)
        assertEquals(first.entry.id, second.entry.id)
        val faces = SubtitleFontFaces(
            regularFaceId = second.entry.normalizedFaces().first { it.style == SubtitleFonts.STYLE_REGULAR }.id,
            italicFaceId = second.entry.normalizedFaces().first { it.style == SubtitleFonts.STYLE_ITALIC }.id,
        )
        assertTrue(faces.slots().any { it.faceId == "custom-00000000-0000-0000-0000-000000000002" && it.italic && it.weight == 400 })
    }

    @Test
    fun `an italic uploaded first still joins the regular face later`() {
        val regular = describeSubtitleFontFace("GandhiSans-Regular.otf", fontBytes("Gandhi Sans", "Regular"))
        val italic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytes("Gandhi Sans", "Italic"))

        val first = planSubtitleFontImport(emptyList(), italic, "custom-00000000-0000-0000-0000-000000000002")
        val second = planSubtitleFontImport(first.fonts, regular, "custom-00000000-0000-0000-0000-000000000001")

        assertEquals(1, second.fonts.size)
        assertEquals("custom-00000000-0000-0000-0000-000000000002", second.entry.id)
        assertEquals(2, second.entry.normalizedFaces().size)
        assertEquals(
            setOf(SubtitleFonts.STYLE_REGULAR, SubtitleFonts.STYLE_ITALIC),
            second.entry.normalizedFaces().map { it.style }.toSet()
        )
    }

    @Test
    fun `a family with only a regular face does not invent an italic face`() {
        val regular = describeSubtitleFontFace("GandhiSans-Regular.otf", fontBytes("Gandhi Sans", "Regular"))
        val plan = planSubtitleFontImport(emptyList(), regular, "custom-00000000-0000-0000-0000-000000000001")

        val faces = SubtitleFontFaces(regularFaceId = plan.entry.normalizedFaces().single().id)
        val slots = faces.slots()

        assertEquals(1, slots.size)
        assertFalse(slots.single().italic)
        assertNotNull(slots.single { it.weight == 400 && !it.italic })
    }

    @Test
    fun `re-importing a different italic replaces the previous italic face`() {
        val italic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytes("Gandhi Sans", "Italic"))
        val otherItalic = describeSubtitleFontFace("GandhiSans-Italic.otf", fontBytes("Gandhi Sans", "Italic"))

        val first = planSubtitleFontImport(emptyList(), italic, "custom-00000000-0000-0000-0000-000000000002")
        val second = planSubtitleFontImport(first.fonts, otherItalic, "custom-00000000-0000-0000-0000-000000000003")

        assertEquals(1, second.fonts.size)
        assertEquals("custom-00000000-0000-0000-0000-000000000002", second.replacedFaceId)
        assertEquals(
            listOf(SubtitleFontFace("custom-00000000-0000-0000-0000-000000000003", SubtitleFonts.STYLE_ITALIC)),
            second.entry.normalizedFaces()
        )
    }

    private val trueType = byteArrayOf(0, 1, 0, 0)

    private fun fontBytes(
        family: String,
        subfamily: String,
        fsSelection: Int? = null,
        weightClass: Int = 400,
    ): ByteArray {
        val tables = mutableListOf<Pair<String, ByteArray>>()
        tables += "name" to nameTable(family, subfamily)
        if (fsSelection != null) {
            tables += "OS/2" to os2Table(weightClass = weightClass, fsSelection = fsSelection)
        }
        return sfnt(tables)
    }

    private fun fontBytesWithoutNames(): ByteArray = sfnt(emptyList())

    private fun sfnt(tables: List<Pair<String, ByteArray>>): ByteArray {
        val headerSize = 12 + tables.size * 16
        val offsets = mutableListOf<Int>()
        var cursor = headerSize
        tables.forEach { (_, data) ->
            offsets += cursor
            cursor += (data.size + 3) and 3.inv()
        }
        val buffer = ByteBuffer.allocate(cursor)
        buffer.put(trueType)
        buffer.putShort(tables.size.toShort())
        buffer.putShort(0)
        buffer.putShort(0)
        buffer.putShort(0)
        tables.forEachIndexed { index, (tag, data) ->
            buffer.put(tag.take(4).padEnd(4).encodeToByteArray())
            buffer.putInt(0)
            buffer.putInt(offsets[index])
            buffer.putInt(data.size)
        }
        tables.forEach { (_, data) ->
            buffer.put(data)
            while (buffer.position() % 4 != 0) buffer.put(0.toByte())
        }
        return buffer.array()
    }

    private fun nameTable(family: String, subfamily: String): ByteArray {
        val names = listOf(1 to family, 2 to subfamily)
        val encoded = names.map { (id, text) -> id to text.toByteArray(Charsets.UTF_16BE) }
        val stringOffset = 6 + encoded.size * 12
        var stringCursor = 0
        val buffer = ByteBuffer.allocate(stringOffset + encoded.sumOf { it.second.size })
        buffer.putShort(0)
        buffer.putShort(encoded.size.toShort())
        buffer.putShort(stringOffset.toShort())
        encoded.forEach { (id, value) ->
            buffer.putShort(3)
            buffer.putShort(1)
            buffer.putShort(0x409)
            buffer.putShort(id.toShort())
            buffer.putShort(value.size.toShort())
            buffer.putShort(stringCursor.toShort())
            stringCursor += value.size
        }
        encoded.forEach { (_, value) -> buffer.put(value) }
        return buffer.array()
    }

    private fun os2Table(weightClass: Int, fsSelection: Int): ByteArray {
        val bytes = ByteArray(96)
        val buffer = ByteBuffer.wrap(bytes)
        buffer.putShort(0, 4.toShort())
        buffer.putShort(4, weightClass.toShort())
        buffer.putShort(62, fsSelection.toShort())
        return bytes
    }
}
