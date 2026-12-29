// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

typealias Table = List<List<String>>

/**
 * Finds the pictures and tables inside Office files that are zip packages: Microsoft's
 * docx/pptx/xlsx family and OpenDocument. Older formats (doc, ppt, xls, rtf) are not.
 */
object EmbeddedParts {
    private val pictureFolder = Regex("""(?:word|ppt|xl)/media/[^/]+|Pictures/[^/]+""")

    /** Formats Android and other apps can show. Drawings (emf, wmf, svg) are left out. */
    private val pictureTypes = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")
    private val slide = Regex("""ppt/slides/slide\d+\.xml""")

    private val mainParts = listOf("word/document.xml", "ppt/presentation.xml", "xl/workbook.xml", "content.xml")

    /** False for the older formats, and for other zip files such as Apple's iWork. */
    fun isOfficePackage(file: File): Boolean =
        runCatching { ZipFile(file).use { zip -> mainParts.any { zip.getEntry(it) != null } } }.getOrDefault(false)

    /** Copies the pictures of [document], as they are stored, into [dir] as "1.png", "2.jpg"… */
    fun copyPictures(document: File, dir: File, limit: Int): List<File> = ZipFile(document).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory && pictureFolder.matches(it.name) && extension(it.name) in pictureTypes }
            .sortedWith(compareBy(naturalOrder) { it.name })
            .take(limit)
            .mapIndexed { i, entry ->
                File(dir, "${i + 1}.${extension(entry.name)}").also { target ->
                    zip.getInputStream(entry).use { input -> target.outputStream().use(input::copyTo) }
                }
            }.toList()
    }

    /** The tables of a text document or presentation, in reading order. */
    fun tables(document: File): List<Table> = ZipFile(document).use { zip ->
        val parts = when {
            zip.getEntry("word/document.xml") != null -> listOf("word/document.xml")
            zip.getEntry("content.xml") != null -> listOf("content.xml")
            else -> zip.entries().asSequence().map { it.name }.filter(slide::matches).sortedWith(naturalOrder).toList()
        }
        parts.flatMap { name -> zip.getInputStream(zip.getEntry(name)).use(::readTables) }
    }

    fun readTables(xml: InputStream): List<Table> {
        val handler = TableHandler()
        SAXParserFactory.newInstance().apply { isNamespaceAware = false }.newSAXParser().parse(xml, handler)
        return handler.tables.filter { table -> table.any { row -> row.any(String::isNotBlank) } }
    }

    /** Quotes only what needs it, with Windows line ends, as the CSV standard (RFC 4180) has it. */
    fun toCsv(table: Table): String = buildString {
        for (row in table) {
            row.joinTo(this, ",") { cell ->
                if (cell.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${cell.replace("\"", "\"\"")}\"" else cell
            }
            append("\r\n")
        }
    }

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    /** "image2" before "image10". */
    private val naturalOrder = Comparator<String> { a, b ->
        val split = Regex("""\d+|\D+""")
        val x = split.findAll(a).map { it.value }.toList()
        val y = split.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val m = x[i].toBigIntegerOrNull()
            val n = y[i].toBigIntegerOrNull()
            val order = if (m != null && n != null) m.compareTo(n) else x[i].compareTo(y[i])
            if (order != 0) return@Comparator order
        }
        x.size.compareTo(y.size)
    }

    /**
     * Collects tables from Word (w:tbl), PowerPoint (a:tbl) and OpenDocument (table:table). A
     * table inside a cell becomes a table of its own, after the one around it.
     */
    private class TableHandler : DefaultHandler() {
        val tables = mutableListOf<Table>()

        private class Open(val slot: Int) {
            val rows = mutableListOf<List<String>>()
            var row: MutableList<String>? = null
            var cell: StringBuilder? = null
            var span = 1
            var paragraphs = 0
        }

        private val open = ArrayDeque<Open>()
        private val finished = mutableListOf<Table?>()
        private var inText = false

        override fun startElement(uri: String?, localName: String?, name: String, attributes: Attributes) {
            if (name in TABLE) {
                open.addLast(Open(finished.size))
                finished.add(null)
                return
            }
            val table = open.lastOrNull() ?: return
            when (name) {
                "w:tr", "a:tr", "table:table-row" -> table.row = mutableListOf()
                "w:tc", "a:tc", "table:table-cell", "table:covered-table-cell" -> {
                    table.cell = StringBuilder()
                    table.paragraphs = 0
                    // OpenDocument repeats equal cells; huge counts are padding up to the last column.
                    table.span = attributes.getValue("table:number-columns-repeated")?.toIntOrNull()?.takeIf { it <= MAX_REPEAT } ?: 1
                }
                // Word leaves merged-away cells out of the row; PowerPoint and OpenDocument keep them.
                "w:gridSpan" -> table.span = attributes.getValue("w:val")?.toIntOrNull()?.coerceIn(1, MAX_REPEAT) ?: 1
                "w:p", "a:p", "text:p", "text:h" -> {
                    if (table.paragraphs++ > 0) table.cell?.append('\n')
                    inText = name.startsWith("text:")
                }
                "w:t", "a:t" -> inText = true
                "w:tab", "text:tab" -> table.cell?.append('\t')
                "w:br", "a:br", "text:line-break" -> table.cell?.append('\n')
                "text:s" -> repeat(attributes.getValue("text:c")?.toIntOrNull()?.coerceIn(1, MAX_REPEAT) ?: 1) { table.cell?.append(' ') }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) open.lastOrNull()?.cell?.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String?, name: String) {
            val table = open.lastOrNull() ?: return
            when (name) {
                in TABLE -> {
                    open.removeLast()
                    finished[table.slot] = table.rows
                    if (open.isEmpty()) {
                        tables += finished.filterNotNull()
                        finished.clear()
                    }
                }
                "w:tr", "a:tr", "table:table-row" -> {
                    table.row?.let(table.rows::add)
                    table.row = null
                }
                "w:tc", "a:tc", "table:table-cell", "table:covered-table-cell" -> {
                    val text = table.cell?.toString().orEmpty().trim()
                    val repeats = name == "table:table-cell"
                    repeat(table.span) { i -> table.row?.add(if (i == 0 || repeats) text else "") }
                    table.cell = null
                    table.span = 1
                }
                "w:t", "a:t", "text:p", "text:h" -> inText = false
            }
        }

        /** Never reads anything the file points to. */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource("".reader())
    }

    private val TABLE = setOf("w:tbl", "a:tbl", "table:table")
    private const val MAX_REPEAT = 256
}
