// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.offlineoffice.app.R
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.pdf.PdfOpenException
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Page thumbnails. Tapping one jumps to it; a long press starts selecting pages to rotate,
 * move, resize, extract to a new PDF or delete. Pages of another PDF can be inserted too.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PagesSheet(session: PdfSession, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by session.revision.collectAsState()
    val selected = remember { mutableStateListOf<Int>() }
    var selecting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var savingImages by remember { mutableStateOf<List<Int>?>(null) }
    var resizing by remember { mutableStateOf<List<Int>?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    val pageCount = session.pageSizes.size

    fun endSelection() {
        selecting = false
        selected.clear()
    }

    fun run(done: String, action: suspend () -> Boolean) {
        busy = true
        scope.launch {
            val ok = runCatching { action() }.getOrElse { false }
            busy = false
            onMessage(if (ok) done else context.getString(R.string.pdf_action_failed))
            if (ok) endSelection()
        }
    }

    // Extract: the chosen pages become a new PDF, written where the user picks.
    var extracting by remember { mutableStateOf<List<Int>>(emptyList()) }
    val extract = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        val pages = extracting
        if (uri == null || pages.isEmpty()) return@rememberLauncherForActivityResult
        run(context.resources.getQuantityString(R.plurals.pdf_pages_extracted, pages.size, pages.size)) {
            val temp = File(context.cacheDir, "extract.pdf")
            try {
                session.extractPages(pages, temp)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
                }
                true
            } finally {
                temp.delete()
            }
        }
    }
    // Insert: every page of a picked PDF goes after the selection (or at the end).
    val insert = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val at = selected.maxOrNull()?.plus(1) ?: pageCount
        busy = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { context.contentResolver.openFileDescriptor(uri, "r") }!!.use { session.insertPdf(it, at) }
            }
            busy = false
            onMessage(
                when {
                    result.exceptionOrNull().let { it is PdfOpenException && it.needsPassword } -> context.getString(R.string.pdf_insert_password_protected)
                    result.getOrNull() == true -> context.getString(R.string.pdf_pages_inserted)
                    else -> context.getString(R.string.pdf_insert_failed)
                },
            )
            if (result.getOrNull() == true) endSelection()
        }
    }

    savingImages?.let { pages ->
        PageImagesDialog(
            session, session.documentName, selection = pages.takeIf { it.size < pageCount },
            onDismiss = { savingImages = null; endSelection() },
        )
    }

    resizing?.let { pages ->
        ResizePagesDialog(
            count = pages.size,
            all = pages.size == pageCount,
            onDismiss = { resizing = null },
            onResize = { paper, orientation ->
                resizing = null
                val sizes = PageResize.plan(session.pageSizes, pages, paper, orientation)
                val paperLabel = context.getString(paper.label)
                if (sizes.isEmpty()) {
                    onMessage(context.resources.getQuantityString(R.plurals.pdf_pages_already_size, pages.size, paperLabel))
                } else {
                    run(context.resources.getQuantityString(R.plurals.pdf_pages_resized, sizes.size, sizes.size, paperLabel)) {
                        session.resizePages(sizes)
                    }
                }
            },
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(16.dp), shape = MaterialTheme.shapes.large) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selecting) stringResource(R.string.pdf_pages_selected_count, selected.size)
                        else stringResource(R.string.pdf_pages_title_count, pageCount),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    if (selecting) {
                        IconButton(onClick = ::endSelection) { Icon(Icons.Outlined.Close, stringResource(R.string.pdf_pages_cancel_selection)) }
                    } else {
                        IconButton(onClick = { selecting = true }, enabled = !busy) { Icon(Icons.Outlined.Checklist, stringResource(R.string.pdf_pages_select)) }
                        IconButton(onClick = { insert.launch(arrayOf("application/pdf")) }, enabled = !busy) {
                            Icon(Icons.Outlined.NoteAdd, stringResource(R.string.pdf_pages_insert))
                        }
                        Box {
                            IconButton(onClick = { moreMenu = true }, enabled = !busy) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.pdf_more)) }
                            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.pdf_pages_resize_all)) },
                                    leadingIcon = { Icon(Icons.Outlined.AspectRatio, null) },
                                    onClick = { moreMenu = false; resizing = session.pageSizes.indices.toList() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.pdf_pages_save_all_images)) },
                                    leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                    onClick = { moreMenu = false; savingImages = session.pageSizes.indices.toList() },
                                )
                            }
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.pdf_close)) }
                    }
                }
                if (selecting) {
                    val sorted = selected.sorted()
                    val any = sorted.isNotEmpty() && !busy
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                        TextButton(onClick = { run(context.getString(R.string.pdf_pages_rotated)) { session.rotatePages(sorted, 1) } }, enabled = any) {
                            Icon(Icons.Outlined.RotateRight, null)
                            Text(stringResource(R.string.pdf_pages_action_rotate))
                        }
                        TextButton(onClick = { moving = true }, enabled = any) {
                            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null)
                            Text(stringResource(R.string.pdf_pages_action_move))
                        }
                        TextButton(onClick = { resizing = sorted }, enabled = any) {
                            Icon(Icons.Outlined.AspectRatio, null)
                            Text(stringResource(R.string.pdf_pages_action_resize))
                        }
                        TextButton(onClick = { extracting = sorted; extract.launch("Pages.pdf") }, enabled = any) {
                            Icon(Icons.Outlined.FileCopy, null)
                            Text(stringResource(R.string.pdf_pages_action_extract))
                        }
                        TextButton(onClick = { savingImages = sorted }, enabled = any) {
                            Icon(Icons.Outlined.Image, null)
                            Text(stringResource(R.string.pdf_pages_action_save_images))
                        }
                        TextButton(onClick = { confirmDelete = true }, enabled = any && sorted.size < pageCount) {
                            Icon(Icons.Outlined.Delete, null)
                            Text(stringResource(R.string.pdf_pages_action_delete))
                        }
                    }
                    Text(
                        stringResource(R.string.pdf_pages_tap_to_select),
                        Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    state = rememberLazyGridState(current.coerceIn(0, (pageCount - 1).coerceAtLeast(0))),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(pageCount) { index ->
                        Thumbnail(
                            session, index, revision,
                            current = index == current,
                            checked = selecting && index in selected,
                            onClick = {
                                when {
                                    !selecting -> onPick(index)
                                    index in selected -> selected.remove(index)
                                    else -> selected.add(index)
                                }
                            },
                            onLongClick = {
                                selecting = true
                                if (index !in selected) selected.add(index)
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        val n = selected.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = {
                Text(
                    if (n == 1) stringResource(R.string.pdf_pages_delete_title_single, selected.first() + 1)
                    else pluralStringResource(R.plurals.pdf_pages_delete_title_multiple, n, n),
                )
            },
            text = {
                Text(pluralStringResource(R.plurals.pdf_pages_delete_message, n))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val pages = selected.sorted()
                    run(context.resources.getQuantityString(R.plurals.pdf_pages_deleted, pages.size, pages.size)) { session.deletePages(pages) }
                }) { Text(stringResource(R.string.pdf_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.pdf_cancel)) } },
        )
    }
    if (moving) {
        var target by remember { mutableStateOf("") }
        val position = target.toIntOrNull()?.takeIf { it in 1..pageCount }
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text(stringResource(R.string.pdf_pages_move_title)) },
            text = {
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it.filter(Char::isDigit).take(6) },
                    label = { Text(stringResource(R.string.pdf_pages_move_position_label, pageCount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(enabled = position != null, onClick = {
                    moving = false
                    val pages = selected.sorted()
                    // The position counts in the document after the move.
                    val dest = (position!! - 1).coerceAtMost(pageCount - pages.size)
                    run(context.getString(R.string.pdf_pages_moved)) { session.movePages(pages, dest) }
                }) { Text(stringResource(R.string.pdf_pages_move)) }
            },
            dismissButton = { TextButton(onClick = { moving = false }) { Text(stringResource(R.string.pdf_cancel)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(
    session: PdfSession,
    index: Int,
    revision: Int,
    current: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val size = session.pageSizes[index]
    val bitmap by produceState<Bitmap?>(null, index, revision) {
        value = runCatching { session.renderPage(index, THUMB_WIDTH_PX) }.getOrNull()
    }
    val highlighted = checked || current
    val pageLabel = stringResource(R.string.pdf_page_number, index + 1)
    Column(
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = pageLabel,
            onLongClickLabel = stringResource(R.string.pdf_select),
            onClick = onClick,
            onLongClick = onLongClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(size.width / size.height)
                .background(Color.White)
                .border(if (highlighted) 3.dp else 1.dp, if (highlighted) MaterialTheme.colorScheme.primary else Color.LightGray),
        ) {
            bitmap?.let { Image(it.asImageBitmap(), pageLabel, Modifier.fillMaxSize()) }
            if (checked) {
                Icon(
                    Icons.Outlined.CheckCircle, stringResource(R.string.pdf_selected),
                    Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.extraLarge),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
    }
}

private const val THUMB_WIDTH_PX = 240
