// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.office

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Fonts the user added (issue #31), for Office documents in scripts or typefaces Android doesn't
 * ship. The engine looks for fonts in its profile's user/fonts folder, subfolders included, each
 * time it starts; every document opens in a new engine process, so added fonts apply to the
 * next document opened.
 */
object OfficeFonts {
    data class Font(val file: File, val name: String)

    /** Too big to be a font anyone would add by hand (the largest CJK collections are ~120 MB). */
    private const val MAX_BYTES = 200L * 1024 * 1024

    private fun dir(context: Context) = File(context.applicationInfo.dataDir, "user/fonts/imported")

    /** The added fonts, by name. Reads files; call off the main thread. */
    fun list(context: Context): List<Font> =
        dir(context).listFiles().orEmpty()
            .filter { it.isFile }
            .map { Font(it, fontName(it) ?: it.nameWithoutExtension) }
            .sortedBy { it.name.lowercase() }

    /**
     * Copies the font at [uri] in, replacing one with the same file name, and returns its name.
     * Throws [IOException] with a message for the user if it isn't a TrueType or OpenType font.
     */
    fun add(context: Context, uri: Uri): String {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "font"
        val dir = dir(context).apply { mkdirs() }
        val temp = File(dir, ".adding")
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException(context.getString(R.string.office_font_error_unreadable, displayName))
            input.use { source ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException(context.getString(R.string.office_font_error_too_large, displayName))
                        out.write(buffer, 0, n)
                    }
                }
            }
            val kind = kind(temp) ?: throw IOException(
                if (isWebFont(temp)) context.getString(R.string.office_font_error_web_font, displayName)
                else context.getString(R.string.office_font_error_not_a_font, displayName)
            )
            val name = fontName(temp) ?: throw IOException(context.getString(R.string.office_font_error_damaged, displayName))
            val base = displayName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_").ifBlank { "font" }
            val target = File(dir, "$base.$kind")
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) throw IOException(context.getString(R.string.office_font_error_save_failed, displayName))
            }
            return name
        } finally {
            temp.delete()
        }
    }

    fun remove(font: Font) {
        font.file.delete()
    }

    /** "ttf", "otf" or "ttc" from the file's first bytes, or null if it isn't one of those. */
    private fun kind(file: File): String? {
        val magic = file.inputStream().use { input -> ByteArray(4).also { if (input.read(it) != 4) return null } }
        return when {
            magic.contentEquals(byteArrayOf(0, 1, 0, 0)) || String(magic, Charsets.ISO_8859_1) == "true" -> "ttf"
            String(magic, Charsets.ISO_8859_1) == "OTTO" -> "otf"
            String(magic, Charsets.ISO_8859_1) == "ttcf" -> "ttc"
            else -> null
        }
    }

    private fun isWebFont(file: File): Boolean {
        val magic = file.inputStream().use { input -> ByteArray(4).also { if (input.read(it) != 4) return false } }
        return String(magic, Charsets.ISO_8859_1).let { it == "wOFF" || it == "wOF2" }
    }

    /**
     * The font's full name ("Noto Sans Bengali Bold") from its name table, or null if it can't be
     * read. For a collection, the first font's.
     */
    fun fontName(file: File): String? = runCatching {
        RandomAccessFile(file, "r").use { f ->
            var font = 0L
            f.seek(0)
            if (f.readInt() == 0x74746366) { // "ttcf"
                f.seek(12)
                font = f.readInt().toLong() and 0xFFFFFFFFL
            }
            f.seek(font + 4)
            val tables = f.readUnsignedShort()
            var nameTable = -1L
            for (i in 0 until tables) {
                f.seek(font + 12 + i * 16L)
                val tag = f.readInt()
                f.skipBytes(4)
                if (tag == 0x6E616D65) { // "name"
                    nameTable = f.readInt().toLong() and 0xFFFFFFFFL
                    break
                }
            }
            if (nameTable < 0) return@use null
            f.seek(nameTable + 2)
            val count = f.readUnsignedShort()
            val strings = nameTable + f.readUnsignedShort()
            // Best first: Windows Unicode US English, any Windows Unicode, then Mac Roman; full
            // name (4) before family name (1).
            var best: String? = null
            var bestScore = -1
            for (i in 0 until count) {
                f.seek(nameTable + 6 + i * 12L)
                val platform = f.readUnsignedShort()
                f.skipBytes(2)
                val language = f.readUnsignedShort()
                val id = f.readUnsignedShort()
                val length = f.readUnsignedShort()
                val offset = f.readUnsignedShort()
                if (id != 4 && id != 1) continue
                val score = (if (id == 4) 4 else 0) + when {
                    platform == 3 && language == 0x409 -> 3
                    platform == 3 || platform == 0 -> 2
                    platform == 1 -> 1
                    else -> continue
                }
                if (score <= bestScore) continue
                val bytes = ByteArray(length)
                f.seek(strings + offset)
                f.readFully(bytes)
                val text = String(bytes, if (platform == 1) Charsets.ISO_8859_1 else Charsets.UTF_16BE).trim()
                if (text.isNotEmpty()) {
                    best = text
                    bestScore = score
                }
            }
            best
        }
    }.getOrNull()
}
