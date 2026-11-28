// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.doc

import android.webkit.MimeTypeMap

/**
 * A kind of file the user can create from scratch. Office files start from a blank template
 * made by the Office engine itself (assets/templates); text files start empty.
 */
enum class NewFileType(
    val category: Category,
    val label: String,
    val extension: String,
    val mimeType: String,
    val suggestedName: String,
) {
    WORD_DOCX(Category.DOCUMENT, "Word document", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Untitled document"),
    WORD_ODT(Category.DOCUMENT, "OpenDocument text", "odt", "application/vnd.oasis.opendocument.text", "Untitled document"),
    WORD_RTF(Category.DOCUMENT, "Rich text", "rtf", "application/rtf", "Untitled document"),
    SHEET_XLSX(Category.SPREADSHEET, "Excel workbook", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Untitled spreadsheet"),
    SHEET_ODS(Category.SPREADSHEET, "OpenDocument spreadsheet", "ods", "application/vnd.oasis.opendocument.spreadsheet", "Untitled spreadsheet"),
    SLIDES_PPTX(Category.PRESENTATION, "PowerPoint presentation", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "Untitled presentation"),
    SLIDES_ODP(Category.PRESENTATION, "OpenDocument presentation", "odp", "application/vnd.oasis.opendocument.presentation", "Untitled presentation"),
    TEXT_TXT(Category.TEXT, "Plain text", "txt", "text/plain", "Untitled"),
    TEXT_MD(Category.TEXT, "Markdown", "md", "text/markdown", "Untitled"),
    TEXT_CSV(Category.TEXT, "CSV table", "csv", "text/csv", "Untitled");

    enum class Category(val title: String) {
        DOCUMENT("Documents"),
        SPREADSHEET("Spreadsheets"),
        PRESENTATION("Presentations"),
        TEXT("Text"),
    }

    val fileName: String get() = "$suggestedName.$extension"

    /** The asset holding this type's blank file, or null when it starts empty. */
    val templateAsset: String? get() = templateFor(extension)

    companion object {
        private val TEMPLATES = setOf("docx", "odt", "rtf", "xlsx", "ods", "pptx", "odp")

        fun templateFor(extension: String): String? =
            extension.lowercase().takeIf { it in TEMPLATES }?.let { "templates/blank.$it" }

        /** MIME type for a file the user names themselves; unknown types are treated as text. */
        fun mimeTypeFor(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            entries.firstOrNull { it.extension == ext }?.let { return it.mimeType }
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "text/plain"
        }
    }
}

/** A file to create: its name (with extension) and MIME type, and the blank content's asset. */
data class NewFile(val name: String, val mimeType: String, val templateAsset: String?) {
    companion object {
        fun of(type: NewFileType) = NewFile(type.fileName, type.mimeType, type.templateAsset)

        /** A file named by the user. An Office extension still gets its blank template, as an
         *  empty Office file is not a valid one; anything else starts empty. */
        fun named(name: String) = NewFile(
            name, NewFileType.mimeTypeFor(name), NewFileType.templateFor(name.substringAfterLast('.', "")),
        )
    }
}
