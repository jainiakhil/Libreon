// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.session

import android.content.Context
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.offlineoffice.app.R
import dev.offlineoffice.app.extract.PdfPictures
import dev.offlineoffice.app.doc.DocumentKind
import dev.offlineoffice.app.text.WordCounter
import dev.offlineoffice.app.ui.viewers.pdf.PdfPicture
import dev.offlineoffice.pdf.AnnotType
import dev.offlineoffice.pdf.FormField
import dev.offlineoffice.pdf.FormType
import dev.offlineoffice.pdf.Highlight
import dev.offlineoffice.pdf.PageRect
import dev.offlineoffice.pdf.PageSize
import dev.offlineoffice.pdf.PdfDocument
import dev.offlineoffice.pdf.PdfOpenException
import dev.offlineoffice.pdf.SearchMatch
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * PDF session: viewing, AcroForm filling, flat-form marks and signatures, saved through PDFium.
 *
 * The loaded file is first copied to a private snapshot that is unlinked once PDFium holds its
 * descriptor, so nothing (e.g. the TabManager refreshing the working copy after a save) can
 * change the bytes PDFium reads lazily, and incremental saves can always append to them.
 */
class PdfSession(override val tabId: String, private val context: Context) : DocumentSession, SaveAdvice, DocumentTools {
    override val kind = DocumentKind.PDF

    /** The file's name, for things made from it (such as page images). */
    var documentName: String = "Document"

    private val _dirty = MutableStateFlow(false)
    override val dirty: StateFlow<Boolean> = _dirty.asStateFlow()

    /** PDFium is single-threaded per document; all calls go through this thread. */
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "pdf-$tabId") }
    private val thread = executor.asCoroutineDispatcher()
    private var document: PdfDocument? = null

    /** The snapshot waiting for a password; deleted once opened. */
    private var lockedSnapshot: File? = null

    /** Page sizes in display points; snapshot state, so viewers follow page edits. */
    var pageSizes: List<PageSize> by mutableStateOf(emptyList())
        private set
    var formType: FormType = FormType.NONE
        private set

    /** True while the document waits for its password (see [unlock]). */
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Bumped after every edit; renders and field lists keyed on it go stale. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()
    override val changes: StateFlow<Int> get() = revision

    /** Runs edits started by the viewer, so they still finish when the viewer goes away. */
    private val editScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Edits still running; main thread only. */
    private val runningEdits = mutableSetOf<Job>()

    /** Set by the viewer: hands over what is being typed or drawn, through [launchEdit]. Main thread. */
    var finishOpenEdits: (() -> Unit)? = null

    /** Copies of the document before each recent edit, newest last (see [undo]). */
    private val undoSteps = ArrayDeque<UndoStep>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private var undoDir: File? = null
    private var password: String? = null

    /** Placed but not yet committed marks (survive the viewer leaving composition). */
    private val _marks = MutableStateFlow<List<PdfMark>>(emptyList())
    val marks: StateFlow<List<PdfMark>> = _marks.asStateFlow()
    private val markIds = AtomicLong(1)

    /** A signature was committed since the last save: Save should default to a new file. */
    private val _signed = MutableStateFlow(false)
    val signed: StateFlow<Boolean> = _signed.asStateFlow()

    /** Page content was rewritten since load, so saves must be full rather than incremental. */
    private var contentEdited = false

    /** The source ends in a classic xref table, so PDFium's incremental output is well-formed. */
    private var incrementalSafe = false

    /** Restored position, consumed once by the viewer. */
    var initialPage = 0
        private set
    var initialOffset = 0
        private set
    var initialZoom = 1f
        private set

    /** Updated by the viewer as the user scrolls and zooms. */
    var currentPage = 0
    /** The page in the middle of the screen; [currentPage] is the topmost one showing. */
    var pageInView = 0
    var currentOffset = 0
    var currentZoom = 1f

    private val fieldCache = HashMap<Int, Pair<Int, List<FormField>>>()
    private val textCache = HashMap<Int, Pair<Int, String>>()
    private val highlightCache = HashMap<Int, Pair<Int, List<Highlight>>>()
    private val renderCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    override suspend fun load(file: File, viewState: String?) = withContext(thread) {
        undoDir = File(file.parentFile, ".pdf-undo-$tabId").apply { deleteRecursively() }
        val snapshot = File(file.parentFile, ".pdf-open-${System.nanoTime()}.pdf")
        file.copyTo(snapshot, overwrite = true)
        incrementalSafe = PdfXref.endsWithClassicXref(snapshot)
        viewState?.let {
            val json = JSONObject(it)
            initialPage = json.optInt("page")
            initialOffset = json.optInt("offset")
            initialZoom = json.optDouble("zoom", 1.0).toFloat().coerceIn(MIN_ZOOM, MAX_ZOOM)
            _signed.value = json.optBoolean("signed")
            contentEdited = false
        }
        try {
            openSnapshot(snapshot, null)
        } catch (e: PdfOpenException) {
            if (!e.needsPassword) {
                snapshot.delete()
                throw e
            }
            lockedSnapshot = snapshot
            _locked.value = true
        }
    }

    /** Tries [password] on a locked document. Returns false if it was wrong. */
    suspend fun unlock(password: String): Boolean = withContext(thread) {
        val snapshot = lockedSnapshot ?: return@withContext true
        try {
            openSnapshot(snapshot, password)
            this@PdfSession.password = password
            lockedSnapshot = null
            _locked.value = false
            true
        } catch (e: PdfOpenException) {
            if (!e.needsPassword) throw e
            false
        }
    }

    private fun openSnapshot(snapshot: File, password: String?) {
        val doc = ParcelFileDescriptor.open(snapshot, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfDocument.open(it, password) }
        snapshot.delete() // PDFium keeps its own descriptor; the data lives until close.
        document = doc
        pageSizes = (0 until doc.pageCount).map(doc::pageSize)
        formType = doc.formType
        initialPage = initialPage.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
        currentPage = initialPage
        pageInView = initialPage
        currentOffset = initialOffset
        currentZoom = initialZoom
    }

    // --- rendering ---

    /** Whole page at [widthPx]; cached until the next edit. */
    suspend fun renderPage(index: Int, widthPx: Int): Bitmap {
        val key = "$index:${_revision.value}:$widthPx"
        renderCache.get(key)?.let { return it }
        return withContext(thread) {
            val doc = checkNotNull(document) { "session closed" }
            val size = pageSizes[index]
            val heightPx = (widthPx * size.height / size.width).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).also { doc.render(index, it) }
        }.also { renderCache.put(key, it) }
    }

    /** Whole page at [widthPx] for saving as an image: not cached, as it is large and used once. */
    suspend fun renderForExport(index: Int, widthPx: Int): Bitmap = withContext(thread) {
        val doc = checkNotNull(document) { "session closed" }
        val size = pageSizes[index]
        val heightPx = (widthPx * size.height / size.width).toInt().coerceAtLeast(1)
        Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).also { doc.render(index, it) }
    }

    /**
     * The part ([left], [top], [width] x [height] pixels) of page [index] drawn at
     * [pageWidthPx] x [pageHeightPx]. Used for sharp detail when zoomed in.
     */
    suspend fun renderRegion(index: Int, pageWidthPx: Int, pageHeightPx: Int, left: Int, top: Int, width: Int, height: Int): Bitmap =
        withContext(thread) {
            val doc = checkNotNull(document) { "session closed" }
            Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                .also { doc.render(index, it, -left, -top, pageWidthPx, pageHeightPx) }
        }

    /** The picture at (x, y) display points on page [index], if any. */
    suspend fun pictureAt(index: Int, x: Float, y: Float): PdfPicture? = withContext(thread) {
        document?.pictureAt(index, x, y, PdfPictures.MIN_SIDE)?.let { (which, rect) -> PdfPicture(index, which, rect, _revision.value) }
    }

    /** Writes [picture] into [dir] as a file named [name]; null if the page has changed since. */
    suspend fun writePicture(picture: PdfPicture, dir: File, name: String): File? = withContext(thread) {
        val doc = document?.takeIf { picture.revision == _revision.value } ?: return@withContext null
        val (width, height) = doc.pictureSizes(picture.page).getOrNull(picture.which) ?: return@withContext null
        dir.mkdirs()
        PdfPictures.write(doc, picture.page, picture.which, width, height, dir, name)
    }

    /** Adds the pictures of [pages] to [pictures], leaving the viewer room to draw in between. */
    suspend fun collectPictures(pictures: PdfPictures, pages: IntRange, onPage: (page: Int, count: Int) -> Unit) {
        for (index in pages) {
            if (pictures.full) return
            onPage(index, pageSizes.size)
            withContext(thread) { pictures.addPage(checkNotNull(document) { "session closed" }, index) }
        }
    }

    // --- search ---

    /** Searches every page in order, reporting each page's matches to [onPage] as found. */
    suspend fun search(query: String, onPage: (List<SearchMatch>) -> Unit) {
        if (query.isBlank()) return
        for (index in pageSizes.indices) {
            val matches = withContext(thread) { document?.search(index, query) ?: emptyList() }
            if (matches.isNotEmpty()) onPage(matches)
        }
    }

    // --- text, selection and highlights ---

    /** Page [index]'s text (string index = character index), cached per revision. */
    suspend fun pageText(index: Int): String {
        val rev = _revision.value
        textCache[index]?.takeIf { it.first == rev }?.let { return it.second }
        return withContext(thread) { document?.pageText(index).orEmpty() }.also { textCache[index] = rev to it }
    }

    /** The character under (x, y) display points on page [index], or -1. */
    suspend fun charIndexAt(index: Int, x: Float, y: Float, tolerance: Float): Int =
        withContext(thread) { document?.charIndexAt(index, x, y, tolerance) ?: -1 }

    suspend fun textRects(index: Int, start: Int, end: Int): List<PageRect> =
        if (end <= start) emptyList() else withContext(thread) { document?.textRects(index, start, end) ?: emptyList() }

    /** Highlight annotations on page [index], cached per revision. */
    suspend fun highlights(index: Int): List<Highlight> {
        val rev = _revision.value
        highlightCache[index]?.takeIf { it.first == rev }?.let { return it.second }
        return withContext(thread) { document?.highlights(index) ?: emptyList() }.also { highlightCache[index] = rev to it }
    }

    /** Marks characters [start, end) of page [index] with a highlight (or underline, strike-out…). */
    suspend fun highlight(index: Int, start: Int, end: Int, argb: Int, type: AnnotType = AnnotType.HIGHLIGHT): Boolean {
        val text = pageText(index).let { it.substring(start.coerceIn(0, it.length), end.coerceIn(0, it.length)) }
        return edit { doc ->
            val rects = doc.textRects(index, start, end)
            rects.isNotEmpty() && doc.addHighlight(index, rects, argb, text.trim(), type)
        }
    }

    suspend fun removeHighlight(highlight: Highlight): Boolean = edit { it.removeAnnotation(highlight.page, highlight.annotIndex) }

    /** The text of a note (or any annotation). */
    suspend fun annotationText(highlight: Highlight): String =
        withContext(thread) { document?.annotationText(highlight.page, highlight.annotIndex).orEmpty() }

    suspend fun linkAt(index: Int, x: Float, y: Float): dev.offlineoffice.pdf.PdfLink? =
        withContext(thread) { runCatching { document?.linkAt(index, x, y) }.getOrNull() }

    // --- annotations ---

    /** Adds a freehand drawing of [strokes] ([x, y, ...] display points each) to page [index]. */
    suspend fun addInk(index: Int, strokes: List<FloatArray>, argb: Int, width: Float) = edit { it.addInk(index, strokes, argb, width) }

    suspend fun addShape(index: Int, rect: PageRect, ellipse: Boolean, argb: Int, width: Float) =
        edit { it.addShape(index, rect, ellipse, argb, width) }

    suspend fun addNote(index: Int, x: Float, y: Float, text: String, argb: Int) = edit { it.addNote(index, x, y, text, argb) }

    // --- pages ---

    suspend fun deletePages(indices: List<Int>) = editPages { it.deletePages(indices) }

    suspend fun rotatePages(indices: List<Int>, quarterTurns: Int) = editPages { it.rotatePages(indices, quarterTurns) }

    /** Gives the pages in [sizes] (index to new size) their new size, content scaled to fit and centred. */
    suspend fun resizePages(sizes: Map<Int, PageSize>) = editPages { it.resizePages(sizes) }

    suspend fun movePages(indices: List<Int>, destIndex: Int) = editPages { it.movePages(indices, destIndex) }

    /** Inserts every page of the PDF in [source] before page [insertAt]. Throws [PdfOpenException]. */
    suspend fun insertPdf(source: ParcelFileDescriptor, insertAt: Int): Boolean = editPages { it.importPages(source, insertAt) > 0 }

    /** Writes the pages at [indices] as a new PDF to [target]; the document itself is unchanged. */
    suspend fun extractPages(indices: List<Int>, target: File) = withContext(thread) {
        checkNotNull(document) { "session closed" }.extractPages(indices, target)
    }

    /** A page-structure edit: the page list is reread, pending marks go and the next save is full. */
    private suspend fun editPages(block: (PdfDocument) -> Boolean): Boolean {
        val ok = edit(block = block)
        if (ok) {
            withContext(thread) { document?.let { doc -> pageSizes = (0 until doc.pageCount).map(doc::pageSize) } }
            contentEdited = true
            _marks.value = emptyList()
            currentPage = currentPage.coerceIn(0, (pageSizes.size - 1).coerceAtLeast(0))
        }
        return ok
    }

    /** Text the viewer has selected, for the word count. */
     var selectedText: String? = null

    // --- DocumentTools ---

    override val findRequests = findRequestFlow()

    override suspend fun wordCount(): WordCount {
        if (document == null) return WordCount(null, null, R.string.doc_word_count_pdf_locked)
        var words = 0
        var chars = 0
        for (index in pageSizes.indices) {
            val text = pageText(index)
            withContext(Dispatchers.Default) {
                words += WordCounter.count(text)
                chars += WordCounter.countChars(text)
            }
        }
        val selection = selectedText?.takeIf { it.isNotBlank() }?.let { Count(WordCounter.count(it), WordCounter.countChars(it)) }
        val note = if (words == 0 && pageSizes.isNotEmpty()) R.string.doc_word_count_pdf_no_text else null
        return WordCount(Count(words, chars), selection, note)
    }

    // --- forms ---

    /** Form widgets on page [index], cached per revision. */
    suspend fun fields(index: Int): List<FormField> {
        if (formType == FormType.NONE) return emptyList()
        val rev = _revision.value
        fieldCache[index]?.takeIf { it.first == rev }?.let { return it.second }
        return withContext(thread) { document?.formFields(index) ?: emptyList() }
            .also { fieldCache[index] = rev to it }
    }

    suspend fun setText(field: FormField, text: String) = edit { it.setText(field, text) }

    suspend fun selectOption(field: FormField, option: Int, selected: Boolean = true) = edit { it.selectOption(field, option, selected) }

    suspend fun click(field: FormField) = edit { it.click(field) }

    // --- marks ---

    fun nextMarkId(): Long = markIds.getAndIncrement()

    fun putMark(mark: PdfMark) {
        _marks.update { list -> list.filterNot { it.id == mark.id } + mark }
        if (!mark.isBlank) noteOpenEdit()
    }

    private val PdfMark.isBlank: Boolean get() = this is PdfMark.Text && text.isBlank()

    /** Something was typed, drawn or placed that is not in the document yet: it can be saved now. */
    fun noteOpenEdit() {
        _dirty.value = true
    }

    /** Starts an edit from the main thread; [finishEdits] waits for it. */
    fun launchEdit(block: suspend () -> Unit) {
        val job = editScope.launch { block() }
        runningEdits += job
        job.invokeOnCompletion { editScope.launch { runningEdits -= job } }
    }

    override suspend fun finishEdits() = withContext(Dispatchers.Main.immediate) {
        finishOpenEdits?.invoke()
        runningEdits.toList().joinAll()
        for (mark in _marks.value) {
            if (mark.isBlank) removeMark(mark.id)
            else if (!commit(mark)) throw IOException(context.getString(R.string.doc_pdf_commit_mark_failed, mark.page + 1))
        }
    }

    fun removeMark(id: Long) = _marks.update { list -> list.filterNot { it.id == id } }

    /** Writes [mark] into the document and drops it from the pending list. */
    suspend fun commit(mark: PdfMark): Boolean {
        val ok = edit(undoRestores = mark) { doc ->
            when (mark) {
                is PdfMark.Text -> doc.insertText(
                    mark.page, mark.text, mark.rect.left, MarkGeometry.baselineFor(mark.rect),
                    MarkGeometry.fontSizeFor(mark.rect), mark.argb,
                    mark.rect.takeIf { mark.background != null }, mark.background ?: 0,
                )
                is PdfMark.Symbol -> doc.insertPath(
                    mark.page, MarkGeometry.symbolPoints(mark.rect, mark.cross), MarkGeometry.symbolStroke(mark.rect), mark.argb,
                )
                is PdfMark.Signature -> doc.insertImage(mark.page, mark.image, mark.rect, mark.asAnnotation)
            }
        }
        if (ok) {
            if (mark !is PdfMark.Signature || !mark.asAnnotation) contentEdited = true
            if (mark is PdfMark.Signature) _signed.value = true
            removeMark(mark.id)
        }
        return ok
    }

    /**
     * Runs [block] on the document. A copy of the document from just before is kept, so [undo]
     * can go back; [undoRestores] is a placed mark that undoing this edit puts back, still editable.
     */
    private suspend fun edit(undoRestores: PdfMark? = null, block: (PdfDocument) -> Boolean): Boolean {
        val ok = withContext(thread) {
            val doc = document ?: return@withContext false
            val step = keepUndoCopy(doc, undoRestores)
            val done = try {
                block(doc)
            } catch (e: Exception) {
                step?.file?.delete()
                throw e
            }
            if (done && step != null) pushUndo(step) else step?.file?.delete()
            done
        }
        if (ok) {
            documentChanged()
            _dirty.value = true
        }
        return ok
    }

    private fun documentChanged() {
        fieldCache.clear()
        textCache.clear()
        highlightCache.clear()
        renderCache.evictAll()
        _revision.update { it + 1 }
    }

    // --- undo ---

    private class UndoStep(val file: File, val signed: Boolean, val restoreMark: PdfMark?)

    /** Saves a full copy of [doc] as it is now; null if that fails (the edit still goes ahead). */
    private fun keepUndoCopy(doc: PdfDocument, restoreMark: PdfMark?): UndoStep? {
        val dir = undoDir ?: return null
        return try {
            dir.mkdirs()
            val copy = File(dir, "${System.nanoTime()}.pdf")
            doc.saveTo(copy, incremental = false)
            UndoStep(copy, _signed.value, restoreMark)
        } catch (e: Exception) {
            Log.w(TAG, "no undo copy for this edit", e)
            null
        }
    }

    private fun pushUndo(step: UndoStep) = synchronized(undoSteps) {
        undoSteps.addLast(step)
        // Keep the newest steps within a count and a disk budget (big scans get fewer steps).
        while (undoSteps.size > 1 && (undoSteps.size > MAX_UNDO_STEPS || undoSteps.sumOf { it.file.length() } > UNDO_BUDGET_BYTES)) {
            undoSteps.removeFirst().file.delete()
        }
        _canUndo.value = true
    }

    /**
     * Takes back the last edit (filled field, placed text, mark or signature, annotation or page
     * change) by reopening the copy kept before it. A placed mark comes back still editable.
     */
    suspend fun undo(): Undone? {
        val step = withContext(thread) {
            val step = synchronized(undoSteps) { undoSteps.removeLastOrNull().also { _canUndo.value = undoSteps.isNotEmpty() } }
                ?: return@withContext null
            try {
                val restored = ParcelFileDescriptor.open(step.file, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfDocument.open(it, password) }
                document?.close()
                document = restored
                pageSizes = (0 until restored.pageCount).map(restored::pageSize)
                formType = restored.formType
                // The document is no longer the loaded bytes plus edits, so the next save is full.
                contentEdited = true
                step
            } catch (e: Exception) {
                Log.w(TAG, "undo failed", e)
                null
            } finally {
                step.file.delete() // PDFium keeps its own descriptor.
            }
        } ?: return null
        documentChanged()
        currentPage = currentPage.coerceIn(0, (pageSizes.size - 1).coerceAtLeast(0))
        // Still counts as changed: the tab keeps its recovery copy until the next save.
        _dirty.value = true
        _signed.value = step.signed
        val mark = step.restoreMark?.takeIf { it.page in pageSizes.indices }?.also(::putMark)
        return Undone(mark)
    }

    /** What [undo] brought back: a placed mark that is editable again, if any. */
    class Undone(val restoredMark: PdfMark?)

    private fun dropUndo() = synchronized(undoSteps) {
        undoSteps.forEach { it.file.delete() }
        undoSteps.clear()
        _canUndo.value = false
    }

    // --- DocumentSession ---

    override fun captureViewState(): String = JSONObject()
        .put("page", currentPage)
        .put("offset", currentOffset)
        .put("zoom", currentZoom.toDouble())
        .put("signed", _signed.value)
        .toString()

    override suspend fun writeTo(target: File) = withContext(thread) {
        val doc = document
        if (doc == null) {
            // Still locked: nothing can have changed, so the snapshot is the document.
            checkNotNull(lockedSnapshot) { "session closed" }.copyTo(target, overwrite = true)
            return@withContext
        }
        doc.saveTo(target, incremental = !contentEdited && incrementalSafe)
    }

    override fun markSaved() {
        _dirty.value = false
        _signed.value = false
    }

    /** Also for a signature that is placed but not committed, since saving commits it. */
    override val prefersSaveAsNew: Boolean get() = _signed.value || _marks.value.any { it is PdfMark.Signature }

    override fun suggestedSaveName(displayName: String): String {
        val base = displayName.removeSuffix(".pdf").removeSuffix(".PDF").trimEnd().removeSuffix(" (signed)")
        return "$base (signed).pdf"
    }

    override suspend fun close() {
        editScope.cancel()
        withContext(thread) {
            document?.close()
            document = null
            lockedSnapshot?.delete()
            lockedSnapshot = null
            renderCache.evictAll()
            dropUndo()
            undoDir?.deleteRecursively()
        }
        executor.shutdown()
    }

    companion object {
        /** Hard bounds on the zoom (1 = page width fits the screen); the viewer narrows them. */
        const val MIN_ZOOM = 0.2f
        const val MAX_ZOOM = 100f
        private const val TAG = "PdfSession"
        private const val MAX_UNDO_STEPS = 30
        private const val UNDO_BUDGET_BYTES = 300L * 1024 * 1024
    }
}
