package io.github.jackwener.dsh.core.capability.tools

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import io.github.jackwener.dsh.core.platform.BoundedIo
import io.github.jackwener.dsh.core.platform.ReadLimits
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Text extraction for documents file_read cannot show as plain text: PDF (pdfbox-android), docx, xlsx, pptx.
 *
 * Both formats are hostile by nature: a 2 MB `.xlsx` may hold hundreds of MB of XML once inflated, and
 * a scanned PDF's images are decoded into the parser's scratch space. Extraction therefore works
 * against a **character budget** ([MAX_CHARS] by default): it stops reading the parts once the budget
 * is spent, instead of building the whole document and letting the caller truncate afterwards. Only
 * the parts actually needed for the requested pages/text are inflated.
 */
object DocText {
    class Extracted(val text: String, val note: String, val truncated: Boolean = false)

    /** What file_read hands the model: long enough for a chapter, short enough to stay in context. */
    const val MAX_CHARS = 100_000
    /** PDF parsing scratch: past this, PDFBox spills to its own scratch file instead of growing the heap. */
    private const val PDF_MAIN_MEMORY = 16L shl 20

    @Volatile private var pdfReady = false

    /** PDF text of pages [from]..[to] (1-based, inclusive; clamped), at most [maxChars] characters. */
    fun pdf(context: Context, file: File, from: Int, to: Int, maxChars: Int = MAX_CHARS): Extracted {
        if (!pdfReady) { PDFBoxResourceLoader.init(context.applicationContext); pdfReady = true }
        val doc = try {
            // Mixed mode: a big page image or a font-heavy PDF goes to a scratch file, not to the Java heap.
            PDDocument.load(file, MemoryUsageSetting.setupMixed(PDF_MAIN_MEMORY))
        } catch (e: Throwable) {
            val encrypted = e.javaClass.simpleName.contains("Password") || e is NoClassDefFoundError || e.message?.contains("encrypt", true) == true
            throw IllegalStateException(if (encrypted) "This PDF is password-protected or encrypted; it cannot be read." else "Cannot open this PDF: ${e.message}")
        }
        doc.use {
            val n = it.numberOfPages
            val a = from.coerceIn(1, maxOf(n, 1)); val b = to.coerceIn(a, maxOf(n, 1))
            val text = PDFTextStripper().apply { startPage = a; endPage = b; sortByPosition = true }.getText(it).trim()
            val cut = text.length > maxChars
            val body = if (cut) text.take(maxChars) else text
            val more = if (b < n) "; more pages: use pages=\"${b + 1}-${minOf(n, b + (b - a + 1))}\"" else ""
            val scanned = if (body.isBlank()) " — no text layer (a scanned PDF); use screen tools on a viewer or ask the user" else ""
            val clipped = if (cut) "; cut at $maxChars characters (use a smaller page range)" else ""
            return Extracted(body, "PDF, $n page(s), showing pages $a-$b$more$scanned$clipped", cut)
        }
    }

    /** Word / Excel / PowerPoint (Office Open XML) text, or null for other formats. */
    fun office(file: File, maxChars: Int = MAX_CHARS): Extracted? {
        val ext = file.extension.lowercase()
        if (ext !in setOf("docx", "xlsx", "pptx")) return null
        ZipFile(file).use { zip ->
            /** One XML part, inflated with a size budget (the archive may decompress into hundreds of MB). */
            fun entry(name: String, limit: Int = ReadLimits.OFFICE_XML): String? =
                zip.getEntry(name)?.let { e: ZipEntry ->
                    // A part whose *inflated* size is already known and absurd is refused before inflating it.
                    if (e.size > limit) throw IllegalStateException("$name is ${e.size} bytes, larger than the $limit-byte limit")
                    BoundedIo.readZipEntryTruncated(zip.getInputStream(e), limit)
                }
            return when (ext) {
                "docx" -> {
                    val xml = entry("word/document.xml") ?: ""
                    val text = xmlText(xml, paragraph = "</w:p>", tab = "<w:tab/>")
                    clipped(text, maxChars, "Word document")
                }
                "pptx" -> {
                    val slides = zip.entries().asSequence().map { it.name }.filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                        .sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }.toList()
                    val out = StringBuilder()
                    var done = 0
                    for ((i, s) in slides.withIndex()) {
                        if (out.length >= maxChars) break
                        out.append("--- slide ${i + 1} ---\n").append(xmlText(entry(s) ?: "", paragraph = "</a:p>"))
                        done = i + 1
                    }
                    Extracted(out.take(maxChars).toString(),
                        "PowerPoint, ${slides.size} slide(s)" + if (done < slides.size) "; stopped after $done (long document)" else "",
                        done < slides.size || out.length > maxChars)
                }
                else -> {
                    // sharedStrings can be most of an xlsx: read it bounded, and keep at most what a budget needs.
                    val sharedXml = entry("xl/sharedStrings.xml", ReadLimits.OFFICE_XML) ?: ""
                    val shared = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(sharedXml)
                        .map { m -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(m.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList()
                    val sheets = zip.entries().asSequence().map { it.name }.filter { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
                        .sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }.toList()
                    val out = StringBuilder()
                    var readSheets = 0
                    var rows = 0
                    var full = false
                    for ((i, s) in sheets.withIndex()) {
                        if (full) break
                        out.append("--- sheet ${i + 1} ---\n")
                        val xml = entry(s) ?: ""
                        for (row in Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
                            if (out.length >= maxChars) { full = true; break }
                            val cells = Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).map { c ->
                                val attrs = c.groupValues[1]; val body = c.groupValues[2]
                                val v = Regex("<v>(.*?)</v>").find(body)?.groupValues?.get(1)
                                when {
                                    "t=\"s\"" in attrs -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                                    "t=\"inlineStr\"" in attrs -> Regex("<t[^>]*>(.*?)</t>").findAll(body).joinToString("") { unescape(it.groupValues[1]) }
                                    else -> v?.let(::unescape) ?: ""
                                }
                            }.toList()
                            if (cells.any { it.isNotBlank() }) { out.append(cells.joinToString("\t")).append('\n'); rows++ }
                        }
                        readSheets = i + 1
                        if (out.length >= maxChars) full = true
                    }
                    val short = readSheets < sheets.size || out.length > maxChars
                    Extracted(out.take(maxChars).toString(),
                        "Excel, ${sheets.size} sheet(s) (tab-separated; formulas shown as their last values)" +
                            (if (short) "; stopped after $readSheets sheet(s), $rows row(s) (long document)" else ""),
                        short)
                }
            }
        }
    }

    private fun clipped(text: String, maxChars: Int, note: String): Extracted =
        Extracted(text.take(maxChars), note + if (text.length > maxChars) "; cut at $maxChars characters" else "", text.length > maxChars)

    private fun xmlText(xml: String, paragraph: String, tab: String? = null): String {
        var s = xml.replace(paragraph, "\n")
        if (tab != null) s = s.replace(tab, "\t")
        s = s.replace(Regex("<w:br[^>]*/>"), "\n").replace(Regex("<[^>]+>"), "")
        return unescape(s).replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
