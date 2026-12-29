// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.offlineoffice.app.R
import dev.offlineoffice.app.session.PdfSession
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Image formats pages can be saved in. */
enum class PageImageFormat(@StringRes val label: Int, val extension: String, val mimeType: String, val compress: Bitmap.CompressFormat, val quality: Int) {
    JPEG(R.string.pdf_page_images_format_jpeg, "jpg", "image/jpeg", Bitmap.CompressFormat.JPEG, 92),
    PNG(R.string.pdf_page_images_format_png, "png", "image/png", Bitmap.CompressFormat.PNG, 100),
}

/** Resolution: dots per inch of the page. */
enum class PageImageQuality(@StringRes val label: Int, val dpi: Int) {
    STANDARD(R.string.pdf_page_images_quality_standard, 150),
    HIGH(R.string.pdf_page_images_quality_high, 300),
}

/**
 * Saves pages of a PDF as images (issue #16): to the gallery, in a folder of their own
 * (Pictures/Libreon/<document name>), or straight to another app with Share. Saving to the
 * gallery needs no permission: Android lets an app add its own pictures.
 *
 * [selection] is the pages picked in the Pages sheet; without it every page is saved.
 */
@Composable
fun PageImagesDialog(session: PdfSession, documentName: String, selection: List<Int>?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(PageImageFormat.JPEG) }
    var quality by remember { mutableStateOf(PageImageQuality.STANDARD) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val pages = selection?.sorted() ?: session.pageSizes.indices.toList()
    val base = imageBaseName(documentName)

    fun export(share: Boolean) {
        progress = 0 to pages.size
        scope.launch {
            val result = runCatching {
                // Images from an earlier share are no longer needed.
                if (share) withContext(Dispatchers.IO) { File(context.cacheDir, "share/images").deleteRecursively() }
                val uris = mutableListOf<Uri>()
                pages.forEachIndexed { done, page ->
                    progress = done to pages.size
                    uris += writePage(context, session, page, base, format, quality, share)
                }
                uris
            }
            progress = null
            result.onSuccess { uris ->
                if (share) {
                    shareImages(context, uris, format)
                } else {
                    Toast.makeText(
                        context,
                        context.resources.getQuantityString(R.plurals.pdf_page_images_saved, uris.size, uris.size, base),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                onDismiss()
            }.onFailure {
                Toast.makeText(
                    context,
                    context.getString(R.string.pdf_page_images_save_failed, it.message ?: it.javaClass.simpleName),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = {
            Text(
                if (pages.size == 1) stringResource(R.string.pdf_page_images_title_single, pages.first() + 1)
                else pluralStringResource(R.plurals.pdf_page_images_title_multiple, pages.size, pages.size),
            )
        },
        text = {
            val busy = progress
            if (busy != null) {
                Column {
                    Text(stringResource(R.string.pdf_page_images_progress, busy.first + 1, busy.second))
                    LinearProgressIndicator(
                        progress = { busy.first / busy.second.toFloat().coerceAtLeast(1f) },
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            } else {
                Column {
                    if (selection == null) {
                        Text(
                            stringResource(R.string.pdf_page_images_select_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Choice(stringResource(R.string.pdf_page_images_format), PageImageFormat.entries, format, { it.label }) { format = it }
                    Choice(stringResource(R.string.pdf_page_images_quality), PageImageQuality.entries, quality, { it.label }) { quality = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = { export(share = false) }, enabled = progress == null) { Text(stringResource(R.string.pdf_page_images_save_to_gallery)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { export(share = true) }, enabled = progress == null) { Text(stringResource(R.string.pdf_page_images_share)) }
                TextButton(onClick = onDismiss, enabled = progress == null) { Text(stringResource(R.string.pdf_cancel)) }
            }
        },
    )
}

@Composable
private fun <T> Choice(title: String, options: List<T>, chosen: T, label: (T) -> Int, onChoose: (T) -> Unit) {
    Text(title, Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        options.forEach { option ->
            Row(
                Modifier.selectable(selected = option == chosen, role = Role.RadioButton) { onChoose(option) }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = option == chosen, onClick = null)
                Text(stringResource(label(option)), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** "Report (final).pdf" → "Report (final)", safe as a folder and file name. */
private fun imageBaseName(documentName: String): String =
    documentName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().take(80).ifBlank { "Document" }

/**
 * Renders [page] and writes it: into the gallery, or (for [forShare]) into the cache's share
 * folder, which only the app picked in the share sheet is given access to.
 */
private suspend fun writePage(
    context: Context,
    session: PdfSession,
    page: Int,
    base: String,
    format: PageImageFormat,
    quality: PageImageQuality,
    forShare: Boolean,
): Uri {
    val size = session.pageSizes[page]
    val widthPx = (size.width / 72f * quality.dpi).toInt().coerceIn(1, MAX_SIDE_PX)
    val bitmap = session.renderForExport(page, widthPx)
    try {
        val name = "$base - page ${page + 1}.${format.extension}"
        return withContext(Dispatchers.IO) {
            if (forShare) {
                val dir = File(context.cacheDir, "share/images").apply { mkdirs() }
                val file = File(dir, name)
                file.outputStream().use { if (!bitmap.compress(format.compress, format.quality, it)) throw IOException(context.getString(R.string.pdf_page_images_encode_failed)) }
                FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Libreon/$base")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                    ?: throw IOException(context.getString(R.string.pdf_page_images_gallery_refused))
                try {
                    resolver.openOutputStream(uri)!!.use { if (!bitmap.compress(format.compress, format.quality, it)) throw IOException(context.getString(R.string.pdf_page_images_encode_failed)) }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                uri
            }
        }
    } finally {
        bitmap.recycle()
    }
}

private fun shareImages(context: Context, uris: List<Uri>, format: PageImageFormat) {
    if (uris.isEmpty()) return
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = format.mimeType
    send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}

/** Very large pages (posters, maps) are capped so the image still fits in memory. */
private const val MAX_SIDE_PX = 6000
