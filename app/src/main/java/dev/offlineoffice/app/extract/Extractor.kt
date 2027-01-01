// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import android.content.Context
import android.os.ParcelFileDescriptor
import dev.offlineoffice.app.doc.DocumentKind
import dev.offlineoffice.app.session.DocumentSession
import dev.offlineoffice.app.session.OfficeSession
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.app.tabs.TabManager
import dev.offlineoffice.app.text.CsvParser
import dev.offlineoffice.pdf.PdfDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A table as a CSV [file]; [sheet] is its name in a spreadsheet, [firstRow] a preview. */
data class ExtractedTable(val file: File, val sheet: String?, val rows: Int, val columns: Int, val firstRow: String)

/** [limited] means there were more pictures than are offered. */
data class Extracted(val pictures: List<File>, val tables: List<ExtractedTable>, val limited: Boolean)

/** Takes the pictures and tables out of an open document (issue #37), with its unsaved edits. */
class Extractor(private val context: Context, private val tabs: TabManager) {

    /** Files other apps may be given live under the cache's share/ folder; each run starts it anew. */
    private val dir = File(context.cacheDir, "share/extract")

    /** [page]: only look at this page of a PDF. */
    suspend fun run(session: DocumentSession, page: Int?, onPage: (page: Int, count: Int) -> Unit): Extracted {
        val pictureDir = File(dir, "pictures")
        val tableDir = File(dir, "tables")
        val work = File(context.cacheDir, "extract")
        withContext(Dispatchers.IO) {
            listOf(dir, work).forEach { it.deleteRecursively() }
            listOf(pictureDir, tableDir, work).forEach { it.mkdirs() }
        }
        try {
            return when (session) {
                is PdfSession -> {
                    session.finishEdits()
                    val pictures = PdfPictures(pictureDir, MAX_PICTURES)
                    session.collectPictures(pictures, page?.let { it..it } ?: session.pageSizes.indices, onPage)
                    Extracted(pictures.files, emptyList(), pictures.full)
                }
                is OfficeSession -> fromOffice(session, work, pictureDir, tableDir, onPage)
                else -> Extracted(emptyList(), emptyList(), false)
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { work.deleteRecursively() }
        }
    }

    private suspend fun fromOffice(session: OfficeSession, work: File, pictureDir: File, tableDir: File, onPage: (Int, Int) -> Unit): Extracted {
        val copy = File(work, "copy")
        tabs.exportCopy(session.tabId, copy)
        val known = withContext(Dispatchers.IO) { EmbeddedParts.isOfficePackage(copy) }
        val pictures = if (known) {
            withContext(Dispatchers.IO) { EmbeddedParts.copyPictures(copy, pictureDir, MAX_PICTURES) }
        } else {
            // Older formats (doc, ppt, xls) and iWork: through a PDF the engine writes.
            val pdf = File(work, "copy.pdf")
            tabs.exportCopy(session.tabId, pdf, asPdf = true)
            withContext(Dispatchers.IO) {
                PdfDocument.open(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { document ->
                    val found = PdfPictures(pictureDir, MAX_PICTURES)
                    for (page in 0 until document.pageCount) {
                        ensureActive()
                        if (!found.full) found.addPage(document, page)
                    }
                    found.files
                }
            }
        }
        val tables = when {
            session.kind == DocumentKind.SPREADSHEET -> {
                val sheets = File(work, "sheets").apply { mkdirs() }
                session.exportSheets(sheets).map { it to it.nameWithoutExtension.substringAfter('-', "") }
                    .mapIndexed { i, (file, sheet) -> withContext(Dispatchers.IO) { describe(file.copyTo(File(tableDir, "${i + 1}.csv")), sheet.ifBlank { null }) } }
                    .filter { it.firstRow.isNotEmpty() } // Blank sheets.
            }
            known -> withContext(Dispatchers.IO) {
                EmbeddedParts.tables(copy).mapIndexed { i, table ->
                    describe(File(tableDir, "${i + 1}.csv").apply { writeText(EmbeddedParts.toCsv(table)) }, null)
                }
            }
            else -> emptyList()
        }
        return Extracted(pictures, tables, pictures.size >= MAX_PICTURES)
    }

    private fun describe(file: File, sheet: String?): ExtractedTable {
        val rows = CsvParser.parse(file.readText(), delimiter = ',')
        return ExtractedTable(
            file, sheet, rows.size, rows.maxOfOrNull { it.size } ?: 0,
            rows.firstOrNull { row -> row.any(String::isNotBlank) }.orEmpty().filter(String::isNotBlank).joinToString(" · ").replace('\n', ' ').take(120),
        )
    }

    private companion object {
        const val MAX_PICTURES = 300
    }
}
