// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import dev.offlineoffice.app.R
import java.io.IOException
import java.io.OutputStream

/**
 * Puts new files where other apps find them, or hands them to one. Android lets an app add its
 * own pictures and downloads without a permission.
 */
object SharedFiles {
    /** "Report (final).pdf" → "Report (final)", safe as a folder and file name. */
    fun baseName(documentName: String): String =
        safeName(documentName.substringBeforeLast('.'))

    fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().take(80).ifBlank { "Document" }

    /** Adds a picture to the gallery, in Pictures/Libreon/[folder]. */
    fun addPicture(context: Context, name: String, mimeType: String, folder: String, write: (OutputStream) -> Unit): Uri =
        add(context, MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Environment.DIRECTORY_PICTURES}/Libreon/$folder", name, mimeType, write)

    /** Adds a file to Download/Libreon/[folder]. */
    fun addDownload(context: Context, name: String, mimeType: String, folder: String, write: (OutputStream) -> Unit): Uri =
        add(context, MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Environment.DIRECTORY_DOWNLOADS}/Libreon/$folder", name, mimeType, write)

    private fun add(context: Context, collection: Uri, path: String, name: String, mimeType: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: throw IOException(context.getString(R.string.pdf_page_images_gallery_refused))
        try {
            resolver.openOutputStream(uri)!!.use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    fun share(context: Context, uris: List<Uri>, mimeType: String) {
        if (uris.isEmpty()) return
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = mimeType
        send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null))
    }
}
