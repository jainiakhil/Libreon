// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.offlineoffice.app.R
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.app.ui.viewers.pdf.PdfPicture
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Actions for a picture held in a PDF: save it to the gallery, copy it or share it. */
@Composable
fun PictureBar(session: PdfSession, picture: PdfPicture, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(picture) { mutableStateOf(false) }

    fun run(action: suspend (File) -> Unit) {
        busy = true
        scope.launch {
            try {
                // Only the last picture is kept: one that was copied has to stay for pasting.
                val dir = File(context.cacheDir, "share/picture")
                withContext(Dispatchers.IO) { dir.deleteRecursively() }
                val base = SharedFiles.baseName(session.documentName)
                val name = context.getString(R.string.extract_file_picture, base, "${picture.page + 1}-${picture.which + 1}")
                action(checkNotNull(session.writePicture(picture, dir, name)))
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, R.string.extract_held_failed, Toast.LENGTH_LONG).show()
                busy = false
            }
        }
    }

    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 4.dp) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.extract_held), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge)
            TextButton(
                onClick = {
                    run { file ->
                        withContext(Dispatchers.IO) {
                            SharedFiles.addPicture(context, file.name, mimeType(file), SharedFiles.baseName(session.documentName)) { out -> file.inputStream().use { it.copyTo(out) } }
                        }
                        Toast.makeText(context, context.resources.getQuantityString(R.plurals.extract_saved_pictures, 1, 1), Toast.LENGTH_LONG).show()
                    }
                },
                enabled = !busy,
            ) { Text(stringResource(R.string.ui_save)) }
            TextButton(
                onClick = {
                    run { file ->
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newUri(context.contentResolver, file.name, uri(context, file)))
                    }
                },
                enabled = !busy,
            ) { Text(stringResource(R.string.pdf_copy)) }
            TextButton(onClick = { run { SharedFiles.share(context, listOf(uri(context, it)), mimeType(it)) } }, enabled = !busy) {
                Text(stringResource(R.string.pdf_page_images_share))
            }
            IconButton(onClick = onDone) { Icon(Icons.Outlined.Close, stringResource(R.string.pdf_selection_clear)) }
        }
    }
}

private fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
