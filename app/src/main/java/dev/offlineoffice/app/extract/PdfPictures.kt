// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import android.graphics.Bitmap
import dev.offlineoffice.pdf.PdfDocument
import java.io.File
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * Writes the pictures of a PDF, page by page, into [dir] as "1.png", "2.jpg"… A picture used on
 * several pages (a logo, a background) is written once, and tiny ones (bullets, rules) are skipped.
 */
class PdfPictures(private val dir: File, private val limit: Int) {
    private val seen = HashSet<String>()
    private val _files = mutableListOf<File>()
    val files: List<File> get() = _files
    val full: Boolean get() = _files.size >= limit

    /** Call on the document's own thread. */
    fun addPage(document: PdfDocument, page: Int) {
        document.pictureSizes(page).forEachIndexed { which, (width, height) ->
            if (full) return
            if (width < MIN_SIDE || height < MIN_SIDE) return@forEachIndexed
            val target = write(document, page, which, width, height, dir, "${_files.size + 1}") ?: return@forEachIndexed
            if (seen.add(fingerprint(target))) _files += target else target.delete()
        }
    }

    private fun fingerprint(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Smaller pictures are bullets and rules. */
        const val MIN_SIDE = 24
        private const val MAX_PIXELS = 36_000_000.0

        /**
         * Writes picture [which] of [page] into [dir] as [name].jpg or .png; null when it cannot be
         * drawn. Photos keep their original JPEG file; everything else becomes a PNG.
         */
        fun write(document: PdfDocument, page: Int, which: Int, width: Int, height: Int, dir: File, name: String): File? {
            val jpeg = document.pictureJpeg(page, which)
            val target = File(dir, "$name.${if (jpeg != null) "jpg" else "png"}")
            if (jpeg != null) target.writeBytes(jpeg) else if (!drawPng(document, page, which, width, height, target)) return null
            return target
        }

        private fun drawPng(document: PdfDocument, page: Int, which: Int, width: Int, height: Int, target: File): Boolean {
            // Very large scans are scaled down so they fit in memory.
            val scale = sqrt(MAX_PIXELS / (width.toDouble() * height)).coerceAtMost(1.0)
            val bitmap = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                if (!document.drawPicture(page, which, bitmap)) return false
                return target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
