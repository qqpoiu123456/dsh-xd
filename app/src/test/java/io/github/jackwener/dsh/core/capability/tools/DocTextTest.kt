package io.github.jackwener.dsh.core.capability.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Office extraction works against a character budget: a spreadsheet with tens of thousands of rows
 * (or an archive that inflates into hundreds of MB of XML) must be cut while reading, not after the
 * whole document has been built — that build is what used to exhaust the heap.
 */
class DocTextTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(name: String, entries: Map<String, String>): File {
        val f = File(tmp.root, name)
        ZipOutputStream(f.outputStream()).use { out ->
            for ((path, body) in entries) {
                out.putNextEntry(ZipEntry(path))
                out.write(body.toByteArray())
                out.closeEntry()
            }
        }
        return f
    }

    private fun sheet(rows: Int, cols: Int = 3, text: String = "cell"): String =
        buildString {
            append("""<?xml version="1.0"?><worksheet><sheetData>""")
            repeat(rows) { r ->
                append("<row r=\"${r + 1}\">")
                repeat(cols) { c -> append("<c r=\"X$c\" t=\"inlineStr\"><is><t>$text-$r-$c</t></is></c>") }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }

    @Test fun `a huge spreadsheet is cut at the character budget`() {
        val f = zip("big.xlsx", mapOf(
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst count="0"></sst>""",
            "xl/worksheets/sheet1.xml" to sheet(rows = 20_000),
        ))
        val doc = DocText.office(f, maxChars = 4_000)!!
        assertEquals(4_000, doc.text.length)
        assertTrue(doc.truncated)
        assertTrue("note was: ${doc.note}", doc.note.contains("stopped after"))
    }

    @Test fun `a small spreadsheet is returned whole with its rows tab separated`() {
        val f = zip("small.xlsx", mapOf(
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst><si><t>甲</t></si><si><t>乙</t></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                <row r="2"><c r="A2"><v>42</v></c></row>
            </sheetData></worksheet>""",
        ))
        val doc = DocText.office(f, maxChars = 10_000)!!
        assertTrue(doc.text.contains("甲\t乙"))
        assertTrue(doc.text.contains("42"))
        assertTrue(!doc.truncated)
    }

    @Test fun `slides stop being read once the budget is spent`() {
        val entries = mutableMapOf<String, String>()
        repeat(40) { i ->
            entries["ppt/slides/slide${i + 1}.xml"] =
                """<?xml version="1.0"?><p:sld><a:p><a:t>slide $i ${"x".repeat(200)}</a:t></a:p></p:sld>"""
        }
        val f = zip("deck.pptx", entries)
        val doc = DocText.office(f, maxChars = 500)!!
        assertEquals(500, doc.text.length)
        assertTrue(doc.truncated)
        assertTrue("note was: ${doc.note}", doc.note.contains("stopped after"))
    }

    @Test fun `a non-office extension is not claimed`() {
        val f = File(tmp.root, "notes.txt").also { it.writeText("hi") }
        assertEquals(null, DocText.office(f))
    }
}
