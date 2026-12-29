// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.doc

import android.content.Context
import android.webkit.MimeTypeMap
import androidx.annotation.StringRes
import dev.offlineoffice.app.R

/**
 * A kind of file the user can create from scratch. Office files start from a blank template
 * made by the Office engine itself (assets/templates); text files start empty.
 */
enum class NewFileType(
    val category: Category,
    @StringRes val label: Int,
    val extension: String,
    val mimeType: String,
    @StringRes val suggestedName: Int,
) {
    WORD_DOCX(Category.DOCUMENT, R.string.ui_file_type_docx, "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", R.string.ui_untitled_document),
    WORD_ODT(Category.DOCUMENT, R.string.ui_file_type_odt, "odt", "application/vnd.oasis.opendocument.text", R.string.ui_untitled_document),
    WORD_RTF(Category.DOCUMENT, R.string.ui_file_type_rtf, "rtf", "application/rtf", R.string.ui_untitled_document),
    SHEET_XLSX(Category.SPREADSHEET, R.string.ui_file_type_xlsx, "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", R.string.ui_untitled_spreadsheet),
    SHEET_ODS(Category.SPREADSHEET, R.string.ui_file_type_ods, "ods", "application/vnd.oasis.opendocument.spreadsheet", R.string.ui_untitled_spreadsheet),
    SLIDES_PPTX(Category.PRESENTATION, R.string.ui_file_type_pptx, "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", R.string.ui_untitled_presentation),
    SLIDES_ODP(Category.PRESENTATION, R.string.ui_file_type_odp, "odp", "application/vnd.oasis.opendocument.presentation", R.string.ui_untitled_presentation),
    TEXT_TXT(Category.TEXT, R.string.ui_file_type_txt, "txt", "text/plain", R.string.ui_untitled_generic),
    TEXT_MD(Category.TEXT, R.string.ui_file_type_md, "md", "text/markdown", R.string.ui_untitled_generic),
    TEXT_CSV(Category.TEXT, R.string.ui_file_type_csv, "csv", "text/csv", R.string.ui_untitled_generic);

    enum class Category(@StringRes val title: Int) {
        DOCUMENT(R.string.ui_file_category_documents),
        SPREADSHEET(R.string.ui_file_category_spreadsheets),
        PRESENTATION(R.string.ui_file_category_presentations),
        TEXT(R.string.ui_file_category_text),
    }

    fun fileName(context: Context): String = "${context.getString(suggestedName)}.$extension"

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
        fun of(context: Context, type: NewFileType) = NewFile(type.fileName(context), type.mimeType, type.templateAsset)

        /** A file named by the user. An Office extension still gets its blank template, as an
         *  empty Office file is not a valid one; anything else starts empty. */
        fun named(name: String) = NewFile(
            name, NewFileType.mimeTypeFor(name), NewFileType.templateFor(name.substringAfterLast('.', "")),
        )
    }
}
