// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.extract

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.offlineoffice.app.R
import dev.offlineoffice.app.session.DocumentSession
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.app.tabs.TabManager
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shows the pictures and tables found in a document (issue #37) to pick from. Pictures go to the
 * gallery and tables, as CSV files, to Downloads; or both go to another app with Share. For a PDF
 * it looks at [page] first, as a long document can hold thousands, and at the rest when asked.
 */
@Composable
fun ExtractDialog(session: DocumentSession, documentName: String, tabs: TabManager, page: Int? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<Extracted?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var picked by remember { mutableStateOf(emptySet<File>()) }
    var saving by remember { mutableStateOf(false) }

    val pages = (session as? PdfSession)?.pageSizes?.size ?: 0
    var onlyPage by remember { mutableStateOf(page.takeIf { pages > 1 }) }

    LaunchedEffect(session, onlyPage) {
        progress = null
        found = null
        try {
            val result = Extractor(context.applicationContext, tabs).run(session, onlyPage) { at, count -> if (onlyPage == null) progress = at to count }
            picked = (result.pictures + result.tables.map { it.file }).toSet()
            found = result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(context, context.getString(R.string.extract_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
            onDismiss()
        }
    }

    fun finish(share: Boolean) {
        val all = found ?: return
        val pictures = all.pictures.filter { it in picked }
        val tables = all.tables.filter { it.file in picked }
        saving = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { if (share) prepareShare(context, documentName, pictures, tables) else save(context, documentName, pictures, tables) }
            }
            saving = false
            result.onSuccess { uris ->
                if (share) {
                    SharedFiles.share(context, uris, if (tables.isEmpty()) "image/*" else if (pictures.isEmpty()) "text/csv" else "*/*")
                } else {
                    val lines = listOfNotNull(
                        pictures.size.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.extract_saved_pictures, it, it) },
                        tables.size.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.extract_saved_tables, it, it) },
                    )
                    Toast.makeText(context, lines.joinToString("\n"), Toast.LENGTH_LONG).show()
                }
                onDismiss()
            }.onFailure {
                Toast.makeText(context, context.getString(R.string.extract_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
            }
        }
    }

    val result = found
    val nothing = result != null && result.pictures.isEmpty() && result.tables.isEmpty()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(if (session is PdfSession) R.string.extract_title_pictures else R.string.extract_title)) },
        text = {
            val here = onlyPage
            when {
                result == null || saving -> Column {
                    val at = progress
                    if (at != null && !saving) {
                        Text(stringResource(R.string.extract_looking_page, at.first + 1, at.second))
                        LinearProgressIndicator(progress = { at.first / at.second.toFloat().coerceAtLeast(1f) }, modifier = Modifier.padding(top = 12.dp))
                    } else {
                        Text(stringResource(if (saving) R.string.extract_saving else R.string.extract_looking))
                        LinearProgressIndicator(Modifier.padding(top = 12.dp))
                    }
                }
                here != null -> Column {
                    Text(stringResource(if (nothing) R.string.extract_nothing_page else R.string.extract_on_page, here + 1))
                    TextButton(onClick = { onlyPage = null }) { Text(pluralStringResource(R.plurals.extract_all_pages, pages, pages)) }
                    if (!nothing) Found(result, picked) { picked = it }
                }
                nothing -> Text(stringResource(if (session is PdfSession) R.string.extract_nothing_pdf else R.string.extract_nothing))
                else -> Found(result, picked) { picked = it }
            }
        },
        confirmButton = {
            if (nothing) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.extract_close)) }
            } else {
                TextButton(onClick = { finish(share = false) }, enabled = result != null && !saving && picked.isNotEmpty()) { Text(stringResource(R.string.ui_save)) }
            }
        },
        dismissButton = {
            if (!nothing) Row {
                TextButton(onClick = { finish(share = true) }, enabled = result != null && !saving && picked.isNotEmpty()) { Text(stringResource(R.string.pdf_page_images_share)) }
                TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.ui_cancel)) }
            }
        },
    )
}

@Composable
private fun Found(found: Extracted, picked: Set<File>, onPick: (Set<File>) -> Unit) {
    val files = found.pictures + found.tables.map { it.file }
    fun toggle(file: File, on: Boolean) = onPick(if (on) picked + file else picked - file)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(84.dp),
        modifier = Modifier.heightIn(max = 420.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val all = picked.size == files.size
            CheckRow(all, { onPick(if (all) emptySet() else files.toSet()) }) { Text(stringResource(R.string.extract_all)) }
        }
        if (found.limited) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(stringResource(R.string.extract_limited, found.pictures.size), style = MaterialTheme.typography.bodySmall)
            }
        }
        items(found.pictures, key = { it.name }) { file ->
            Picture(file, file in picked) { toggle(file, it) }
        }
        items(found.tables, key = { "table " + it.file.name }, span = { GridItemSpan(maxLineSpan) }) { table ->
            CheckRow(table.file in picked, { toggle(table.file, it) }) {
                Column {
                    val number = found.tables.indexOf(table) + 1
                    Text(table.sheet ?: stringResource(R.string.extract_table_number, number), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(
                            pluralStringResource(R.plurals.extract_rows, table.rows, table.rows),
                            pluralStringResource(R.plurals.extract_columns, table.columns, table.columns),
                            table.firstRow,
                        ).filter(String::isNotBlank).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckRow(checked: Boolean, onCheck: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onCheck).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        content()
    }
}

@Composable
private fun Picture(file: File, checked: Boolean, onCheck: (Boolean) -> Unit) {
    val thumbnail by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { thumbnail(file) } }
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onCheck),
    ) {
        thumbnail?.let {
            Image(it.asImageBitmap(), stringResource(R.string.extract_picture, file.nameWithoutExtension), Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), RoundedCornerShape(4.dp))) {
            Checkbox(checked = checked, onCheckedChange = null)
        }
    }
}

private fun thumbnail(file: File): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / (sample * 2) >= 240) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal fun mimeType(file: File) = when (val type = file.extension) {
    "jpg" -> "image/jpeg"
    else -> "image/$type"
}

/** "Report picture 3.png", "Report table 1.csv", or "Budget - Sheet1.csv" for a sheet. */
internal fun pictureName(context: Context, base: String, file: File) =
    context.getString(R.string.extract_file_picture, base, file.nameWithoutExtension) + "." + file.extension

private fun tableName(context: Context, base: String, table: ExtractedTable) =
    (table.sheet?.let { "$base - ${SharedFiles.safeName(it)}" } ?: context.getString(R.string.extract_file_table, base, table.file.nameWithoutExtension)) + ".csv"

private fun save(context: Context, documentName: String, pictures: List<File>, tables: List<ExtractedTable>): List<Uri> {
    val base = SharedFiles.baseName(documentName)
    return pictures.map { file ->
        SharedFiles.addPicture(context, pictureName(context, base, file), mimeType(file), base) { out -> file.inputStream().use { it.copyTo(out) } }
    } + tables.map { table ->
        SharedFiles.addDownload(context, tableName(context, base, table), "text/csv", base) { out -> table.file.inputStream().use { it.copyTo(out) } }
    }
}

/** Gives the files their proper names, in the folder other apps may read from. */
private fun prepareShare(context: Context, documentName: String, pictures: List<File>, tables: List<ExtractedTable>): List<Uri> {
    val base = SharedFiles.baseName(documentName)
    val dir = File(context.cacheDir, "share/extract/named").apply { deleteRecursively(); mkdirs() }
    val named = pictures.map { it to pictureName(context, base, it) } + tables.map { it.file to tableName(context, base, it) }
    return named.map { (file, name) -> FileProvider.getUriForFile(context, "${context.packageName}.files", file.copyTo(File(dir, name), overwrite = true)) }
}
