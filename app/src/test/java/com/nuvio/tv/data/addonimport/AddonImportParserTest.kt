package com.nuvio.tv.data.addonimport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AddonImportParserTest {

    @Test
    fun collection_json_reads_transport_urls_and_urls_in_order() {
        val json = """
            {
              "addons": [
                { "transportUrl": "https://one.example/manifest.json", "transportName": "http" },
                { "url": "https://two.example/config?key=1" },
                { "manifest": "https://three.example/" }
              ]
            }
        """.trimIndent()

        val parsed = AddonImportParser.parseCollectionJson(json)

        assertNull(parsed.fatalError)
        assertEquals(
            listOf(
                "https://one.example",
                "https://two.example/config?key=1",
                "https://three.example"
            ),
            parsed.candidates.map { it.url }
        )
    }

    @Test
    fun collection_json_accepts_a_bare_array_and_drops_duplicates() {
        val json = """
            [
              "https://one.example",
              { "transportUrl": "https://one.example/manifest.json" },
              "https://two.example"
            ]
        """.trimIndent()

        val parsed = AddonImportParser.parseCollectionJson(json)

        assertNull(parsed.fatalError)
        assertEquals(listOf("https://one.example", "https://two.example"), parsed.candidates.map { it.url })
        assertEquals(1, parsed.skippedDuplicates)
    }

    @Test
    fun collection_json_without_urls_is_a_fatal_error() {
        val parsed = AddonImportParser.parseCollectionJson("""{"addons": []}""")

        assertNotNull(parsed.fatalError)
        assertEquals(AddonImportParser.NO_URLS_ERROR, parsed.fatalError)
    }

    @Test
    fun collection_json_that_is_not_json_is_a_fatal_error() {
        val parsed = AddonImportParser.parseCollectionJson("<html>not a collection</html>")

        assertEquals(AddonImportParser.INVALID_JSON_ERROR, parsed.fatalError)
    }

    @Test
    fun pasted_list_skips_blank_and_duplicate_lines_and_reports_a_bad_line() {
        val text = listOf(
            "",
            "https://a.example/manifest.json",
            "",
            "https://a.example",
            "https://b.example/",
            "# a comment",
            "not-an-addon-url",
            "https://b.example"
        ).joinToString("\n")

        val parsed = AddonImportParser.parseUrlList(text)

        assertEquals(
            listOf("https://a.example", "https://b.example", null),
            parsed.candidates.map { it.url }
        )
        assertEquals("not-an-addon-url", parsed.candidates.last().raw)
        assertNotNull(parsed.candidates.last().problem)
        assertEquals(2, parsed.skippedBlankLines)
        assertEquals(2, parsed.skippedDuplicates)
        assertEquals(2, parsed.validCount)
    }

    @Test
    fun canonical_url_accepts_stremio_scheme_and_keeps_the_query() {
        assertEquals(
            "https://config.example/eyJhIjoxfQ",
            AddonImportParser.canonicalUrl("stremio://config.example/eyJhIjoxfQ/manifest.json")
        )
        assertEquals(
            "https://config.example/addon?name=test",
            AddonImportParser.canonicalUrl("https://config.example/addon/manifest.json?name=test")
        )
        assertNull(AddonImportParser.canonicalUrl("ftp://config.example"))
        assertNull(AddonImportParser.canonicalUrl("https://"))
    }

    @Test
    fun file_content_that_is_a_json_collection_is_parsed_as_one() {
        val parsed = AddonImportParser.parseFile(
            """{"addons":[{"transportUrl":"https://one.example/manifest.json"}]}"""
        )

        assertNull(parsed.fatalError)
        assertEquals(listOf("https://one.example"), parsed.candidates.map { it.url })
    }

    @Test
    fun file_content_that_is_a_plain_list_is_parsed_as_a_list() {
        val parsed = AddonImportParser.parseFile("https://one.example\nhttps://two.example")

        assertNull(parsed.fatalError)
        assertEquals(listOf("https://one.example", "https://two.example"), parsed.candidates.map { it.url })
    }
}
