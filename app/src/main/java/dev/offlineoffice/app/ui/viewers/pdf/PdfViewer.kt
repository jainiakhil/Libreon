// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import dev.offlineoffice.app.extract.PictureBar
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.app.text.WordCounter
import dev.offlineoffice.app.ui.LocalBarsHidden
import dev.offlineoffice.app.ui.LocalFullScreen
import dev.offlineoffice.app.ui.SlimBar
import dev.offlineoffice.app.ui.openExternalLink
import dev.offlineoffice.pdf.AnnotType
import dev.offlineoffice.pdf.FormType
import kotlinx.coroutines.flow.combine

/**
 * The PDF viewer: continuous pages with pinch/button zoom and sharp re-rendering, thumbnails,
 * search, AcroForm filling, flat-form marks and signatures.
 */
@Composable
fun PdfViewer(session: PdfSession) {
    val locked by session.locked.collectAsState()
    val revision by session.revision.collectAsState()
    if (locked) {
        PasswordPrompt(session)
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState(session.initialPage, session.initialOffset)
    val hScroll = rememberScrollState()
    val onMessage: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val state = remember(session) { PdfViewerState(session, listState, hScroll, scope, context, onMessage) }
    // Saving takes in what is still being typed or drawn, and leaving the viewer keeps it.
    DisposableEffect(state) {
        val finish = state::finishOpenEdits
        session.finishOpenEdits = finish
        onDispose {
            finish()
            if (session.finishOpenEdits === finish) session.finishOpenEdits = null
        }
    }
    // True size: a point is 1/72 inch, and Android draws 160 dp per inch.
    state.actualScale = LocalDensity.current.density * 160f / 72f
    var showThumbnails by remember { mutableStateOf(false) }
    var showSignatures by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (page, offset) ->
                session.currentPage = page
                session.currentOffset = offset
                session.pageInView = state.visiblePage()
            }
    }
    LaunchedEffect(session) { session.findRequests.collect { state.searchOpen = true } }
    // The pens are shared by every document and kept between sessions.
    LaunchedEffect(state) {
        PenStore.load(context)
        combine(PenStore.pens, PenStore.selected) { pens, slot -> pens[slot] }.collect { pen ->
            state.inkColor = pen.color
            state.inkWidth = pen.width
        }
    }
    // Tapping a signature field opens the picker for it.
    LaunchedEffect(state) {
        snapshotFlow { state.signatureTarget }.collect { if (it != null) showSignatures = true }
    }

    // Starting something else ends the eyedropper.
    LaunchedEffect(state.tool, state.drawTool, showSignatures, showThumbnails) {
        if (state.tool != null || state.drawTool != null || showSignatures || showThumbnails) state.eyedropper = null
    }

    Column(Modifier.fillMaxSize()) {
        // Something being placed, drawn or searched for keeps the toolbar in reach.
        val busy = state.searchOpen || state.tool != null || state.drawTool != null || state.eyedropper != null
        AnimatedVisibility(
            visible = !LocalFullScreen.current && (!LocalBarsHidden.current || busy),
            enter = expandVertically(expandFrom = Alignment.Bottom),
            exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
        ) {
            SlimBar {
                PdfToolbar(
                    state = state,
                    onThumbnails = { state.commitEdit(); state.finishDrawing(); showThumbnails = true },
                    onSign = { state.commitEdit(); state.finishDrawing(); state.signatureTarget = null; showSignatures = true },
                )
            }
        }
        if (session.formType == FormType.XFA_FULL) {
            Notice(stringResource(R.string.pdf_xfa_unsupported))
        }
        if (state.searchOpen) SearchBar(state)

        val density = LocalDensity.current
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF5F6368)).clipToBounds()) {
            val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
            state.viewport = viewport
            state.paddingPx = with(density) { 8.dp.toPx() }
            val contentWidth = with(density) { state.contentWidthPx.toDp() }
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(state) { detectPinch(state) }
                    .then(state.eyedropper?.let { dropper -> Modifier.pointerInput(dropper) { detectEyedropper(dropper) } } ?: Modifier)
                    .graphicsLayer {
                        val g = state.gestureScale
                        scaleX = g
                        scaleY = g
                        transformOrigin = TransformOrigin(
                            state.gestureFocal.x / viewport.width.coerceAtLeast(1),
                            state.gestureFocal.y / viewport.height.coerceAtLeast(1),
                        )
                    }
                    .horizontalScroll(hScroll, enabled = state.contentWidthPx > viewport.width),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.width(contentWidth).fillMaxHeight(),
                    contentPadding = PaddingValues(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(session.pageSizes.size) { index -> PdfPageItem(state, index) }
                }
            }
            // Floats over the pages so the layout (and the tap target) does not shift when it goes.
            state.tool?.let { tool ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                    Notice(stringResource(tool.hint), action = stringResource(R.string.pdf_cancel)) { state.tool = null }
                }
            }
            state.eyedropper?.let { dropper ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                    Notice(stringResource(Eyedropper.HINT), action = stringResource(R.string.pdf_cancel)) { state.eyedropper = null }
                }
                EyedropperLoupe(dropper)
            }
            state.selectedPicture?.takeIf { it.revision == revision }?.let { picture ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) { PictureBar(session, picture, state::clearSelection) }
            }
            state.selection?.let { selection ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) { SelectionBar(state, selection) }
            }
            state.selectedHighlight?.let { annotation ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                    val label = if (annotation.type == AnnotType.NOTE) {
                        stringResource(R.string.pdf_annot_note_preview, state.selectedNoteText.orEmpty())
                    } else {
                        stringResource(annotation.type.labelRes())
                    }
                    Notice(label, action = stringResource(R.string.pdf_remove), onAction = state::removeSelectedHighlight)
                }
            }
            state.drawTool?.let { tool ->
                Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) { DrawBar(state, tool) }
            }
            PdfScrollThumb(state, listState, viewport.height, Modifier.align(Alignment.TopEnd))
            Surface(
                Modifier.align(Alignment.BottomEnd).padding(12.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
            ) {
                Text(
                    "${listState.firstVisibleItemIndex + 1} / ${session.pageSizes.size}",
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }

    if (showThumbnails) {
        PagesSheet(
            session = session,
            current = listState.firstVisibleItemIndex,
            onPick = { page -> showThumbnails = false; state.jumpTo(page) },
            onDismiss = { showThumbnails = false },
            onMessage = onMessage,
        )
    }
    state.noteDraft?.let { NoteDialog(onAdd = state::addNote, onDismiss = { state.noteDraft = null }) }
    state.pendingLink?.let { LinkDialog(it, onDismiss = { state.pendingLink = null }) }
    if (showSignatures) {
        SignatureSheet(
            onDismiss = { showSignatures = false; state.signatureTarget = null },
            onPick = { bitmap, initials -> showSignatures = false; state.placeSignature(bitmap, initials) },
            onMessage = onMessage,
        )
    }
}

/** Two-finger pinch: scales the viewport visually, then commits the zoom on release. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectPinch(state: PdfViewerState) {
    awaitEachGesture {
        var pinching = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                if (!pinching) {
                    pinching = true
                    state.commitEdit()
                    state.gestureFocal = event.calculateCentroid(useCurrent = true)
                }
                val min = state.minZoom / state.zoom
                val max = state.maxZoom / state.zoom
                state.gestureScale = (state.gestureScale * event.calculateZoom()).coerceIn(min, max)
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
        if (pinching) state.endPinch()
    }
}

@Composable
private fun PdfToolbar(state: PdfViewerState, onThumbnails: () -> Unit, onSign: () -> Unit) {
    var fillMenu by remember { mutableStateOf(false) }
    var zoomMenu by remember { mutableStateOf(false) }
    var annotateMenu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onThumbnails) { Icon(Icons.Outlined.GridView, stringResource(R.string.pdf_toolbar_pages)) }
            IconButton(onClick = { state.searchOpen = !state.searchOpen; if (!state.searchOpen) state.closeSearch() }) {
                Icon(Icons.Outlined.Search, stringResource(R.string.pdf_toolbar_search))
            }
            IconButton(onClick = { state.zoomBy(1 / 1.25f) }, enabled = state.zoom > state.minZoom * 1.001f) {
                Icon(Icons.Outlined.ZoomOut, stringResource(R.string.pdf_toolbar_zoom_out))
            }
            Box {
                TextButton(onClick = { zoomMenu = true }) { Text("${state.percent}%", style = MaterialTheme.typography.labelLarge) }
                DropdownMenu(expanded = zoomMenu, onDismissRequest = { zoomMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.pdf_zoom_fit_width)) }, onClick = { zoomMenu = false; state.zoomTo(1f) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.pdf_zoom_fit_page)) }, onClick = { zoomMenu = false; state.zoomTo(state.fitPageZoom) })
                    PdfViewerState.ZOOM_PRESETS.forEach { percent ->
                        val zoom = state.zoomForPercent(percent)
                        if (zoom in state.minZoom..state.maxZoom) {
                            DropdownMenuItem(text = { Text("$percent%") }, onClick = { zoomMenu = false; state.zoomTo(zoom) })
                        }
                    }
                }
            }
            IconButton(onClick = { state.zoomBy(1.25f) }, enabled = state.zoom < state.maxZoom * 0.999f) {
                Icon(Icons.Outlined.ZoomIn, stringResource(R.string.pdf_toolbar_zoom_in))
            }
            val canUndo by state.session.canUndo.collectAsState()
            IconButton(onClick = state::undo, enabled = canUndo) {
                Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.pdf_toolbar_undo))
            }
            Spacer(Modifier.width(8.dp))
            Box {
                TextButton(onClick = { state.commitEdit(); annotateMenu = true }) {
                    Icon(Icons.Outlined.Brush, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.pdf_toolbar_annotate))
                }
                DropdownMenu(expanded = annotateMenu, onDismissRequest = { annotateMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_annot_draw)) },
                        leadingIcon = { Icon(Icons.Outlined.Gesture, null) },
                        onClick = { annotateMenu = false; state.startDrawing(DrawTool.INK) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_annot_rectangle)) },
                        leadingIcon = { Icon(Icons.Outlined.CropSquare, null) },
                        onClick = { annotateMenu = false; state.startDrawing(DrawTool.RECT) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_annot_ellipse)) },
                        leadingIcon = { Icon(Icons.Outlined.Circle, null) },
                        onClick = { annotateMenu = false; state.startDrawing(DrawTool.ELLIPSE) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_annot_note)) },
                        leadingIcon = { Icon(Icons.Outlined.StickyNote2, null) },
                        onClick = { annotateMenu = false; state.finishDrawing(); state.tool = PlaceTool.NOTE },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_annot_highlight_or_underline)) },
                        leadingIcon = { Icon(Icons.Outlined.BorderColor, null) },
                        onClick = { annotateMenu = false; state.showMessage(R.string.pdf_annot_highlight_hint) },
                    )
                }
            }
            Box {
                TextButton(onClick = { state.commitEdit(); state.finishDrawing(); fillMenu = true }) {
                    Icon(Icons.Outlined.EditNote, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.pdf_toolbar_fill))
                }
                DropdownMenu(expanded = fillMenu, onDismissRequest = { fillMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.pdf_fill_add_text)) }, onClick = { fillMenu = false; state.tool = PlaceTool.TEXT })
                    DropdownMenuItem(text = { Text(stringResource(R.string.pdf_fill_add_check_mark)) }, onClick = { fillMenu = false; state.tool = PlaceTool.CHECK })
                    DropdownMenuItem(text = { Text(stringResource(R.string.pdf_fill_add_cross_mark)) }, onClick = { fillMenu = false; state.tool = PlaceTool.CROSS })
                }
            }
            TextButton(onClick = onSign) {
                Icon(Icons.Outlined.Draw, null, Modifier.size(20.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.pdf_toolbar_sign))
            }
        }
    }
}

@Composable
private fun SearchBar(state: PdfViewerState) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = state::closeSearch) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.pdf_search_close)) }
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { state.searchQuery = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text(stringResource(R.string.pdf_search_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.runSearch() }),
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { state.searchQuery = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.pdf_clear)) }
                    }
                },
            )
            val total = state.searchMatches.size
            Text(
                when {
                    total == 0 && state.searching -> stringResource(R.string.pdf_search_searching)
                    total == 0 -> ""
                    state.searching -> stringResource(R.string.pdf_search_matches_progress, state.searchIndex + 1, total)
                    else -> stringResource(R.string.pdf_search_matches, state.searchIndex + 1, total)
                },
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            IconButton(onClick = { state.stepMatch(-1) }, enabled = total > 0) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.pdf_search_previous)) }
            IconButton(onClick = { state.stepMatch(1) }, enabled = total > 0) { Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.pdf_search_next)) }
            TextButton(onClick = state::runSearch) { Text(stringResource(R.string.pdf_search_find)) }
        }
    }
}

/** Actions for selected text: its word count, Copy, and highlight colours. */
@Suppress("DEPRECATION") // LocalClipboardManager: the replacement LocalClipboard needs ClipData plumbing for a plain string
@Composable
private fun SelectionBar(state: PdfViewerState, selection: PdfTextSelection) {
    val clipboard = LocalClipboardManager.current
    val words = remember(selection.text) { WordCounter.count(selection.text) }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 4.dp) {
        // Scrolls sideways when the colours and actions do not fit a phone in portrait.
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.pdf_selection_word_count, words, words), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { clipboard.setText(AnnotatedString(selection.text.trim())); state.clearSelection() }) { Text(stringResource(R.string.pdf_copy)) }
            PdfViewerState.HIGHLIGHT_COLORS.forEachIndexed { i, argb ->
                Box(
                    Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .background(Color(argb), CircleShape)
                        .clickable(onClickLabel = stringResource(HIGHLIGHT_LABELS[i]), role = Role.Button) { state.highlightSelection(argb) },
                )
            }
            IconButton(onClick = { state.highlightSelection(UNDERLINE_COLOR, AnnotType.UNDERLINE) }) {
                Icon(Icons.Outlined.FormatUnderlined, stringResource(R.string.pdf_annot_underline))
            }
            IconButton(onClick = { state.highlightSelection(STRIKE_COLOR, AnnotType.STRIKEOUT) }) {
                Icon(Icons.Outlined.FormatStrikethrough, stringResource(R.string.pdf_selection_strike_out))
            }
            IconButton(onClick = state::clearSelection) { Icon(Icons.Outlined.Close, stringResource(R.string.pdf_selection_clear)) }
        }
    }
}

private const val UNDERLINE_COLOR = 0xFF1E88E5.toInt()
private const val STRIKE_COLOR = 0xFFE53935.toInt()

/** While a drawing tool is on: its hint, the pens and Done. */
@Composable
private fun DrawBar(state: PdfViewerState, tool: DrawTool) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 4.dp) {
        PenBar(stringResource(tool.hint), state::finishDrawing)
    }
}

/** Asks for a new note's text. */
@Composable
private fun NoteDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_note_dialog_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.focusRequester(focus),
                placeholder = { Text(stringResource(R.string.pdf_annot_note)) },
                minLines = 3,
            )
        },
        confirmButton = { TextButton(onClick = { onAdd(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.pdf_add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) } },
    )
}

/**
 * Confirms a tapped web or e-mail link before handing it to another app, so a stray tap never
 * leaves the document and the address can be checked first. Libreon itself never goes online.
 */
@Suppress("DEPRECATION") // LocalClipboardManager, as in the selection bar
@Composable
private fun LinkDialog(uri: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val mail = uri.startsWith("mailto:", ignoreCase = true)
    val shown = if (mail) uri.substring(7).substringBefore('?') else uri
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (mail) R.string.pdf_link_email_title else R.string.pdf_link_web_title)) },
        text = { Text(shown, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                openExternalLink(context, uri)
            }) { Text(stringResource(if (mail) R.string.pdf_link_write else R.string.pdf_open)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(shown))
                    onDismiss()
                }) { Text(stringResource(R.string.pdf_copy)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) }
            }
        },
    )
}

@StringRes
private fun AnnotType.labelRes(): Int = when (this) {
    AnnotType.HIGHLIGHT -> R.string.pdf_annot_highlight
    AnnotType.UNDERLINE -> R.string.pdf_annot_underline
    AnnotType.SQUIGGLY -> R.string.pdf_annot_squiggly
    AnnotType.STRIKEOUT -> R.string.pdf_annot_strikeout
    AnnotType.INK -> R.string.pdf_annot_drawing
    AnnotType.SQUARE -> R.string.pdf_annot_rectangle
    AnnotType.CIRCLE -> R.string.pdf_annot_ellipse
    AnnotType.NOTE -> R.string.pdf_annot_note
}

private val HIGHLIGHT_LABELS = listOf(
    R.string.pdf_highlight_yellow,
    R.string.pdf_highlight_green,
    R.string.pdf_highlight_blue,
    R.string.pdf_highlight_pink,
)

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}
