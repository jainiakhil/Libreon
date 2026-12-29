// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.office

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.PointF
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.libreoffice.androidlib.COWebViewClient
import org.libreoffice.androidlib.LOActivity

/**
 * One Word, Excel or PowerPoint document open in the engine and shown in [webView] through
 * the Collabora front-end. Lives in the `:office` process ([OfficeService]); create it on
 * the main thread.
 *
 * The engine edits [file] in place. On Android the engine cannot close a document without
 * ending its process, so there is no close: the process is ended instead ([OfficeClient.close]).
 */
internal class OfficeDocument(private val context: Context, val file: File) {

    sealed interface State {
        data object Loading : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val socket = FakeSocket()
    private val pendingSave = AtomicReference<CompletableDeferred<Boolean>?>(null)
    private val pendingSelection = AtomicReference<CompletableDeferred<String>?>(null)
    private val saveLock = Mutex()

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The engine's own modified flag: set by the first edit, cleared by a save. */
    private val _modified = MutableStateFlow(false)
    val modified: StateFlow<Boolean> = _modified.asStateFlow()

    /** The user pressed Save inside the front-end. */
    private val _saveRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val saveRequests: SharedFlow<Unit> = _saveRequests.asSharedFlow()

    /**
     * Web, e-mail and phone links the user chose to open (after the page's own "External link"
     * confirmation). The app hands them to another app; this process never goes online.
     */
    private val _linkRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val linkRequests: SharedFlow<String> = _linkRequests.asSharedFlow()

    /** Writer's live word count line (null until the engine reports one). */
    private val _wordCount = MutableStateFlow<String?>(null)
    val wordCount: StateFlow<String?> = _wordCount.asStateFlow()

    /** Word only: the page mostly on screen (from 1) and the page count, reported by [PAGE_JS]. */
    private val _page = MutableStateFlow<Pair<Int, Int>?>(null)
    val page: StateFlow<Pair<Int, Int>?> = _page.asStateFlow()

    /** Match counts of find-all searches (0 when nothing matched). */
    private val _searchResults = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val searchResults: SharedFlow<Int> = _searchResults.asSharedFlow()

    private val bridge = LOActivity(object : LOActivity.Listener {
        override fun onEngineMessage(message: ByteArray) = deliver(message)
        override fun onFrontEndMessage(message: String): Boolean = handleFrontEnd(message)
    })

    /** Shown in whatever window currently hosts it; never recreated. */
    val webView: WebView = createWebView()

    /**
     * A physical keyboard is in use. The page then never asks for the on-screen keyboard, so a
     * wrong or stale value leaves the user unable to type (issue #14): it follows the app's
     * live value, and the loaded page is told about every change.
     */
    var hardwareKeyboard: Boolean
        get() = bridge.hardwareKeyboard
        set(value) {
            if (bridge.hardwareKeyboard == value) return
            bridge.hardwareKeyboard = value
            if (_state.value == State.Ready) {
                webView.post { webView.evaluateJavascript("if (window.keyboard) window.keyboard.hardwareKeyboardAttached = $value;", null) }
            }
        }

    /**
     * The user tapped the page of an editable document that is still in reading mode, where the
     * keyboard does not come up until the page's pencil button is tapped (issue #14).
     */
    private val _viewTaps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val viewTaps: SharedFlow<Unit> = _viewTaps.asSharedFlow()

    /**
     * The page needs keyboard focus (editing started, or the keyboard is wanted). The page lives in
     * a window embedded in the app's, which on Android 13 and older only gets focus when the app
     * focuses the view hosting it (issue #27).
     */
    private val _focusRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val focusRequests: SharedFlow<Unit> = _focusRequests.asSharedFlow()

    /** What the app's keyboard relay should do; see [keyboardRelay]. */
    enum class Relay { SHOW, SHOW_ASKED, HIDE, RESET }

    private val _relayRequests = MutableSharedFlow<Relay>(extraBufferCapacity = 8)
    val relayRequests: SharedFlow<Relay> = _relayRequests.asSharedFlow()

    /**
     * The app takes the on-screen keyboard for the page and passes the typing on (Android 12,
     * where the page can't have the keyboard: see the app side's `KeyboardRelay`, issue #33).
     * Typing then arrives through [relayText], [relayDelete] and [relayKey].
     */
    @Volatile var keyboardRelay = false
        set(value) {
            if (field == value) return
            field = value
            if (value && _state.value == State.Ready) webView.post { webView.evaluateJavascript(RELAY_JS, null) }
        }

    fun relayText(text: String) = relayJs("libreonIme.text(${JSONObject.quote(text)})")

    fun relayDelete(count: Int) = relayJs("libreonIme.remove($count)")

    fun relayKey(name: String, modifiers: Int) = relayJs("libreonIme.key(${JSONObject.quote(name)}, $modifiers)")

    private fun relayJs(call: String) = webView.post {
        webView.evaluateJavascript("if (window.libreonIme && app.map && app.map.isEditMode()) $call;", null)
    }

    /** A tap (double-tap or long-press) selected text while editing; the app may point out the menu. */
    private val _tapSelections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val tapSelections: SharedFlow<Unit> = _tapSelections.asSharedFlow()

    /**
     * The user's own scrolling, by finger or flick: how far the page moved, in dp, below 0 when
     * reading on. [OfficeClient.AT_TOP] when a finger pulls down a page that has nothing left above.
     */
    private val _scrolls = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val scrolls: SharedFlow<Int> = _scrolls.asSharedFlow()

    private var readOnly = false

    /** Starts loading. Progress and failures are reported through [state]. */
    suspend fun open(darkTheme: Boolean, readOnly: Boolean) {
        this.darkTheme = darkTheme
        this.readOnly = readOnly
        // The page's scripts need a recent WebView; an old one leaves a blank page, so say why.
        val webViewVersion = WebView.getCurrentWebViewPackage()?.versionName
        val webViewMajor = webViewVersion?.substringBefore('.')?.toIntOrNull()
        if (webViewMajor != null && webViewMajor < MIN_WEBVIEW_MAJOR) {
            _state.value = State.Failed(context.getString(R.string.office_error_webview_old, webViewMajor, MIN_WEBVIEW_MAJOR))
            return
        }
        OfficeEngine.prepare(context)
        val notebookbar = context.resources.configuration.smallestScreenWidthDp >= 600
        val fileUrl = Uri.fromFile(file).toString()
        val author = context.getString(R.string.office_default_author)
        OfficeEngine.call(context) {
            bridge.createCOOLWSD(
                context.applicationInfo.dataDir, context.cacheDir.absolutePath,
                context.packageResourcePath, context.assets, fileUrl,
                if (notebookbar) "notebookbar" else "classic", author,
            )
        }
        val page = Uri.parse(FRONT_END).buildUpon()
            .appendQueryParameter("file_path", fileUrl)
            .appendQueryParameter("lang", "en-US")
            .appendQueryParameter("permission", if (readOnly) "readonly" else "edit")
            .apply { if (notebookbar) appendQueryParameter("userinterfacemode", "notebookbar") }
            .apply { if (darkTheme) appendQueryParameter("darkTheme", "true") }
            .build().toString()
        webView.loadUrl(page)
    }

    private var darkTheme: Boolean? = null

    /** Switches the page between light and dark, as the front-end expects from its host. */
    fun setDarkTheme(dark: Boolean) {
        if (darkTheme == dark) return
        darkTheme = dark
        deliver((if (dark) "mobile: darkthemeactivated" else "mobile: lightthemeactivated").toByteArray())
    }

    /** Saves the document to [file], in its own format. */
    suspend fun save() = saveLock.withLock {
        check(_state.value == State.Ready) { "The document is not open" }
        val result = CompletableDeferred<Boolean>()
        pendingSave.set(result)
        try {
            OfficeEngine.call(context) { bridge.postMobileMessageNative("save dontTerminateEdit=1 dontSaveIfUnmodified=0 extendedData=") }
            val ok = withTimeout(SAVE_TIMEOUT_MS) { result.await() }
            if (!ok) throw IOException(context.getString(R.string.office_error_save_failed))
        } finally {
            pendingSave.compareAndSet(result, null)
        }
    }

    /**
     * Finds [query] through the front-end's own search (which scrolls to and selects the match).
     * With [all] every match is highlighted and counted, reported through [searchResults].
     */
    fun find(query: String, backward: Boolean, all: Boolean) {
        val js = "app.searchService.search(${JSONObject.quote(query)}, $backward, '', ${if (all) 1 else 0})"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    /** Drops search highlights. */
    fun clearFind() = webView.post { webView.evaluateJavascript("app.searchService.resetSelection()", null) }

    /** The current selection as plain text ("" when nothing is selected). */
    suspend fun selectedText(): String {
        check(_state.value == State.Ready) { "The document is still loading" }
        val result = CompletableDeferred<String>()
        pendingSelection.getAndSet(result)?.cancel()
        try {
            OfficeEngine.call(context) { bridge.postMobileMessageNative("gettextselection mimetype=text/plain;charset=utf-8") }
            return withTimeout(SELECTION_TIMEOUT_MS) { result.await() }
        } finally {
            pendingSelection.compareAndSet(result, null)
        }
    }

    /** The page is ready: adds zoom buttons to its toolbar (styled by branding.css). */
    private fun onReady() {
        if (_state.compareAndSet(State.Loading, State.Ready)) {
            addZoomButtons()
            webView.post {
                webView.evaluateJavascript(OPEN_LINKS_JS, null)
                webView.evaluateJavascript(VIEW_TAPS_JS, null)
                webView.evaluateJavascript(TAP_SELECTIONS_JS, null)
                webView.evaluateJavascript(PAGE_JS, null)
                webView.evaluateJavascript(SCROLLS_JS, null)
                webView.evaluateJavascript(BUTTON_TIPS_JS, null)
                webView.evaluateJavascript(KEEP_CONNECTION_JS, null)
                webView.evaluateJavascript(LONG_PRESS_SELECTS_JS, null)
                webView.evaluateJavascript(SHOW_KEYBOARD_JS, null)
                if (keyboardRelay) webView.evaluateJavascript(RELAY_JS, null)
                // The value may have changed while the page loaded.
                webView.evaluateJavascript("if (window.keyboard) window.keyboard.hardwareKeyboardAttached = ${bridge.hardwareKeyboard};", null)
            }
        }
    }

    private fun addZoomButtons() = webView.post {
        webView.evaluateJavascript(ZOOM_BUTTONS_JS, null)
        webView.evaluateJavascript(NOTES_BUTTON_JS, null)
        webView.evaluateJavascript(KEYBOARD_BUTTON_JS, null)
    }

    /**
     * Writes the document to [target], leaving the document itself as it is: as a PDF, or for a
     * .csv [target] every sheet of a spreadsheet as "<target>-<sheet>.csv" beside it.
     */
    suspend fun export(target: File) {
        check(_state.value == State.Ready) { "The document is not open" }
        val csv = target.extension == "csv"
        target.delete()
        OfficeEngine.call(context) { bridge.saveAs(Uri.fromFile(target).toString(), target.extension, if (csv) CSV_ALL_SHEETS else null) }
        if (csv) return // An empty sheet writes no file; the caller looks at what is there.
        if (target.length() == 0L) throw IOException(context.getString(R.string.office_error_pdf_export_failed))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        return WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // The front-end comes from file:///android_asset, which these do not affect.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = COWebViewClient(socket)
            addJavascriptInterface(bridge, "COOLMessageHandler")
            // Looked up per touch: the listener is initialised after this view.
            setOnTouchListener { v, e -> longPressSelects.onTouch(v, e) }
        }
    }

    /** The front-end is in edit mode (it says so with EDITMODE messages). */
    private val _editing = MutableStateFlow(false)
    val editingState: StateFlow<Boolean> = _editing.asStateFlow()
    private var editing by _editing::value

    /**
     * In view mode the front-end selects a word on a double-tap and ignores a long-press, which
     * is where Android users try first. A long-press there is turned into a double-tap.
     */
    private val longPressSelects = object : View.OnTouchListener {
        private var pressedAt: PointF? = null
        private var synthesizing = false
        private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                pressedAt = PointF(e.x, e.y)
            }
        })

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (synthesizing) return false
            // A touch can move the text cursor, away from where the relay's typing would go.
            if (event.actionMasked == MotionEvent.ACTION_UP && keyboardRelay) _relayRequests.tryEmit(Relay.RESET)
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pressedAt = null
            detector.onTouchEvent(event)
            val at = pressedAt
            if (event.actionMasked == MotionEvent.ACTION_UP && at != null && !editing) {
                pressedAt = null
                v.post { doubleTap(v, at) }
            }
            return false
        }

        private fun doubleTap(v: View, at: PointF) {
            synthesizing = true
            val t = SystemClock.uptimeMillis()
            for ((offset, action) in listOf(0L to MotionEvent.ACTION_DOWN, 40L to MotionEvent.ACTION_UP, 120L to MotionEvent.ACTION_DOWN, 160L to MotionEvent.ACTION_UP)) {
                val down = if (offset < 100) t else t + 120
                val e = MotionEvent.obtain(down, t + offset, action, at.x, at.y, 0)
                e.source = InputDevice.SOURCE_TOUCHSCREEN
                v.dispatchTouchEvent(e)
                e.recycle()
            }
            synthesizing = false
        }
    }

    /**
     * Asks Android for the on-screen keyboard. The page normally gets it by focusing its text
     * box, but on some phones (a Galaxy A03 with Gboard, issue #27) the keyboard never came up,
     * so the app asks too. Where it is already up, this changes nothing. [userAsked] is for the
     * keyboard button: an explicit request, which Android honours more readily than an implicit one.
     */
    private fun showKeyboard(userAsked: Boolean = false) {
        // Without window focus Android ignores the request, so ask the app for focus first, then
        // ask for the keyboard again once focus has had time to arrive (issue #27).
        _focusRequests.tryEmit(Unit)
        val flags = if (userAsked) 0 else InputMethodManager.SHOW_IMPLICIT
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return
        val show = {
            if (!webView.hasFocus()) webView.requestFocus()
            imm.showSoftInput(webView, flags)
        }
        show()
        webView.postDelayed({ if (editing) show() }, KEYBOARD_RETRY_MS)
    }

    /** Engine to front-end: queue the message and have the page fetch the queue. */
    private fun deliver(message: ByteArray) {
        // A tile request the engine could not parse (seen while zooming PowerPoint slides) costs
        // only that tile, which the page asks for again, but the page would cover the document
        // with an error dialog. Keep it to the log.
        if (isRejectedTileRequest(message)) {
            Log.w(TAG, "engine rejected a tile request: ${String(message, 0, minOf(message.size, 120))}")
            return
        }
        socket.enqueue(message)
        when (val event = EngineMessages.parse(message)) {
            is EngineEvent.Modified -> _modified.value = event.modified
            is EngineEvent.SaveResult -> pendingSave.get()?.complete(event.success)
            EngineEvent.Loaded -> onReady()
            is EngineEvent.LoadFailed -> _state.value = State.Failed(context.getString(R.string.office_error_engine_load_failed, event.kind))
            is EngineEvent.WordCount -> _wordCount.value = event.text
            is EngineEvent.SearchResults -> _searchResults.tryEmit(event.count)
            EngineEvent.SearchNotFound -> _searchResults.tryEmit(0)
            is EngineEvent.TextSelection -> pendingSelection.get()?.complete(event.text)
            null -> Unit
        }
        webView.post { webView.evaluateJavascript("window.socket.doSend();", null) }
    }

    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    /** What the system clipboard held just after the last copy or cut inside this document. */
    @Volatile private var lastInternalCopy: CharSequence? = null

    /**
     * The engine pastes from its own clipboard, which only knows what was copied inside this
     * document. When the system clipboard holds something else (copied in another app), that is
     * pasted instead. Returns true when it handled the paste.
     */
    private fun pasteFromSystem(): Boolean {
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return false
        val text = item.coerceToText(context)
        if (text.isNullOrEmpty() || text.toString() == lastInternalCopy?.toString()) return false
        val html = item.htmlText
        if (html != null) bridge.paste("text/html", html.toByteArray()) else bridge.paste("text/plain;charset=utf-8", text.toString().toByteArray())
        return true
    }

    private fun isRejectedTileRequest(message: ByteArray): Boolean {
        if (message.size > 120 || !message.startsWithAscii("error:")) return false
        val head = String(message)
        return ("cmd=tile " in head || "cmd=tilecombine " in head) && "kind=invalid" in head
    }

    private fun ByteArray.startsWithAscii(prefix: String): Boolean =
        size >= prefix.length && prefix.indices.all { this[it] == prefix[it].code.toByte() }

    /** Front-end to engine. Returns true to pass the message on. */
    private fun handleFrontEnd(message: String): Boolean {
        val command = message.substringBefore(' ')
        if (command == "uno") {
            when (message.trim()) {
                // The copy reaches the system clipboard shortly after; remember it to recognise it.
                "uno .uno:Copy", "uno .uno:Cut" -> webView.postDelayed({
                    lastInternalCopy = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                }, CLIPBOARD_SETTLE_MS)
                "uno .uno:Paste" -> if (pasteFromSystem()) return false
            }
        }
        when (command) {
            // The page's own Save button. The app's save (which has the engine save, then writes
            // the original) runs instead, so the message is not passed on.
            "save" -> _saveRequests.tryEmit(Unit)
            // The page closed its document view (its "close" button is hidden by branding.css,
            // but this is the safety net). The engine keeps running, so offer Reload rather than
            // leave a blank page.
            "BYE" -> _state.value = State.Failed(context.getString(R.string.office_error_view_closed))
            "hideProgressbar" -> onReady()
            OPEN_LINK -> {
                val url = message.substringAfter(' ', "").trim()
                if (LINK_SCHEMES.any { url.startsWith(it, ignoreCase = true) }) _linkRequests.tryEmit(url)
                return false
            }
            PAGE -> {
                val numbers = message.substringAfter(' ', "").trim().split(' ').mapNotNull { it.toIntOrNull() }
                if (numbers.size == 2 && numbers[1] > 0) _page.value = numbers[0].coerceIn(1, numbers[1]) to numbers[1]
                return false
            }
            "EDITMODE" -> {
                editing = message.substringAfter(' ', "").trim() == "on"
                if (editing) _focusRequests.tryEmit(Unit)
                if (!editing && keyboardRelay) _relayRequests.tryEmit(Relay.HIDE)
            }
            SHOW_KEYBOARD -> {
                if (editing) _focusRequests.tryEmit(Unit)
                if (editing && !bridge.hardwareKeyboard) {
                    if (keyboardRelay) _relayRequests.tryEmit(Relay.SHOW) else webView.post { showKeyboard() }
                }
                return false
            }
            RELAY_FIELD -> {
                if (keyboardRelay && editing) _relayRequests.tryEmit(Relay.SHOW)
                return false
            }
            // The keyboard button: no physical keyboard check, in case the phone reports one it
            // doesn't have (#14) or the page never asks (#27).
            FORCE_KEYBOARD -> {
                if (editing) {
                    if (keyboardRelay) _relayRequests.tryEmit(Relay.SHOW_ASKED) else webView.post { showKeyboard(userAsked = true) }
                }
                return false
            }
            SCROLL -> {
                message.substringAfter(' ', "").trim().toIntOrNull()?.let { _scrolls.tryEmit(it) }
                return false
            }
            TAP_SELECTION -> {
                _tapSelections.tryEmit(Unit)
                return false
            }
            VIEW_TAP -> {
                // Give a tap on the pencil button time to switch to edit mode first.
                if (!editing && !readOnly) webView.postDelayed({ if (!editing) _viewTaps.tryEmit(Unit) }, VIEW_TAP_SETTLE_MS)
                return false
            }
            "LIGHT_SCREEN", "DIM_SCREEN" -> webView.post { webView.keepScreenOn = command == "LIGHT_SCREEN" }
            // Not offered yet: printing, export, and opening links (the app is offline).
            "PRINT", "downloadas", "exportfile", "HYPERLINK", "REQUESTFILECOPY" ->
                Log.i(TAG, "ignored front-end request: $message")
        }
        // Closing the document would end the process (see class comment); the rest only
        // concern upstream's own Activity.
        return command != "save" && command !in BLOCKED
    }

    private companion object {
        const val TAG = "OfficeDocument"
        /** Comma, double quotes, UTF-8, cells as shown, one file per sheet (LibreOffice's CSV filter tokens). */
        const val CSV_ALL_SHEETS = "44,34,76,1,,0,false,true,false,false,false,-1"
        const val FRONT_END = "file:///android_asset/dist/cool.html"
        /** The front-end uses class static blocks (94) and structuredClone (98). */
        const val MIN_WEBVIEW_MAJOR = 98
        const val SAVE_TIMEOUT_MS = 120_000L
        const val SELECTION_TIMEOUT_MS = 10_000L
        const val CLIPBOARD_SETTLE_MS = 600L
        val BLOCKED = setOf(
            "BYE", "PRINT", "SAVE", "downloadas", "exportfile", "DIM_SCREEN", "LIGHT_SCREEN",
            "MOBILEWIZARD", "HYPERLINK", "EDITMODE", "SLIDESHOW", "hideProgressbar", "REQUESTFILECOPY",
        )

        /**
         * Zoom controls in the page's own toolbar, next to its (hidden in view mode) close button:
         * zoom out, the zoom level (a menu of fit width and preset levels; 100% is true size) and
         * zoom in. Zooms jump straight to the new level: the front-end's animated zoom can send
         * tile requests from an in-between zoom, which the engine rejects. Icons follow the page's
         * light or dark theme; branding.css styles them.
         */
        /** Front-end message (made up by [OPEN_LINKS_JS]) asking to open a link elsewhere. */
        const val OPEN_LINK = "LIBREON_OPENLINK"
        val LINK_SCHEMES = listOf("http://", "https://", "mailto:", "tel:")

        /** Front-end message (made up by [SHOW_KEYBOARD_JS]): the page wants to be typed in. */
        const val SHOW_KEYBOARD = "LIBREON_SHOWKEYBOARD"

        /** Front-end message (made up by [RELAY_JS]): a text field of the page itself was focused. */
        const val RELAY_FIELD = "LIBREON_RELAYFIELD"

        /**
         * Typing relayed by the app (see [keyboardRelay]): into a text field of the page itself
         * (find, dialogs) when one has focus, otherwise into the document at its cursor, the way
         * the front-end's own text box sends typing to the engine.
         */
        val RELAY_JS = """
            (function () {
              if (window.libreonIme) return;
              const field = () => {
                const a = document.activeElement;
                const box = app.map && app.map._textInput && app.map._textInput._textArea;
                if (!a || a === box) return null;
                if (a.tagName === 'TEXTAREA' || a.isContentEditable) return a;
                if (a.tagName === 'INPUT' && /^(text|search|email|url|tel|number|password)?${'$'}/.test(a.getAttribute('type') || '')) return a;
                return null;
              };
              const press = (f, key, code) => {
                for (const type of ['keydown', 'keypress', 'keyup']) {
                  f.dispatchEvent(new KeyboardEvent(type, { key: key, code: code, keyCode: key === 'Enter' ? 13 : 0, which: key === 'Enter' ? 13 : 0, bubbles: true, cancelable: true }));
                }
              };
              const input = () => app.map._textInput;
              window.libreonIme = {
                text(t) {
                  const f = field();
                  if (!f) { input()._sendText(t); return; }
                  const lines = t.split('\n');
                  lines.forEach((line, i) => {
                    if (i > 0) press(f, 'Enter', 'Enter');
                    if (line) document.execCommand('insertText', false, line);
                  });
                },
                remove(n) {
                  if (field()) { for (let i = 0; i < n; i++) document.execCommand('delete'); return; }
                  input()._removeTextContent(n, 0);
                },
                key(name, mods) {
                  const f = field();
                  if (f) {
                    if (name === 'RETURN') press(f, 'Enter', 'Enter');
                    else if (name === 'ESCAPE') press(f, 'Escape', 'Escape');
                    else if (name === 'DELETE') document.execCommand('forwardDelete');
                    return;
                  }
                  const code = window.UNOKey && UNOKey[name];
                  if (code === undefined) return;
                  const m = app.UNOModifier;
                  const key = code | ((mods & 1) ? m.SHIFT : 0) | ((mods & 2) ? m.CTRL : 0) | ((mods & 4) ? m.ALT : 0);
                  input()._sendKeyEvent(0, key, 'input');
                  input()._sendKeyEvent(0, key, 'up');
                },
              };
              document.addEventListener('focusin', () => {
                if (field()) window.COOLMessageHandler.postMobileMessage('$RELAY_FIELD');
              }, true);
            })();
        """.trimIndent()

        /** Front-end message (made up by [KEYBOARD_BUTTON_JS]): the keyboard button was tapped. */
        const val FORCE_KEYBOARD = "LIBREON_FORCEKEYBOARD"

        /**
         * A keyboard button at the start of the bottom toolbar in edit mode, for when the on-screen
         * keyboard doesn't come up by itself: it puts the page's text box in focus for typing and
         * asks Android for the keyboard, whether or not a physical keyboard seems to be attached.
         * Typing goes where the text cursor is.
         */
        val KEYBOARD_BUTTON_JS = """
            (function install(attempts) {
              if (document.getElementById('libreon-keyboard')) return;
              if (!document.getElementById('toolbar-down') || !app.map || !app.map._textInput || !app.LOUtil) {
                if (attempts > 0) setTimeout(() => install(attempts - 1), 500);
                return;
              }
              const button = document.createElement('button');
              button.id = 'libreon-keyboard';
              button.title = 'Show keyboard';
              button.setAttribute('aria-label', 'Show keyboard');
              const img = document.createElement('img');
              img.alt = '';
              app.LOUtil.setImage(img, 'lc_keyboardshortcuts.svg', app.map);
              button.appendChild(img);
              // Keep the text box focused: a press on the button would otherwise take the focus.
              button.addEventListener('pointerdown', (e) => e.preventDefault());
              button.addEventListener('mousedown', (e) => e.preventDefault());
              button.addEventListener('click', (e) => {
                e.preventDefault();
                if (!app.map.isEditMode()) return;
                app.map.focus(true);
                window.COOLMessageHandler.postMobileMessage('$FORCE_KEYBOARD');
              });
              const place = () => {
                const first = document.querySelector('#toolbar-down .unotoolbutton');
                if (first && first !== button && first.previousSibling !== button) first.before(button);
              };
              let pending = 0;
              new MutationObserver(() => {
                clearTimeout(pending);
                pending = setTimeout(place, 200);
              }).observe(document.body, { childList: true, subtree: true });
              place();
            })(40)
        """.trimIndent()

        /**
         * Tells the app whenever the page focuses its text box asking for the keyboard (a tap on
         * text in edit mode, with no physical keyboard), so the app can ask Android for it too.
         */
        val SHOW_KEYBOARD_JS = """
            (function install() {
              const input = window.app && app.map && app.map._textInput;
              if (!input) { setTimeout(install, 500); return; }
              if (input.__libreonShowKeyboard) return;
              input.__libreonShowKeyboard = true;
              const focus = input.focus;
              input.focus = function (wantsKeyboard) {
                const result = focus.apply(this, arguments);
                if (wantsKeyboard === true && app.map.isEditMode() && this.canAcceptKeyboardInput() &&
                    !(window.keyboard && window.keyboard.hardwareKeyboardAttached)) {
                  window.COOLMessageHandler.postMobileMessage('$SHOW_KEYBOARD');
                }
                return result;
              };
            })();
        """.trimIndent()

        /** Front-end message (made up by [TAP_SELECTIONS_JS]): a tap selected text. */
        const val TAP_SELECTION = "LIBREON_TAPSELECTION"

        /** How long after asking the app for focus to ask for the keyboard again. */
        const val KEYBOARD_RETRY_MS = 300L

        /**
         * Reports when a double-tap or long-press on a Word document or slide selects text in edit
         * mode (there was no selection when the finger went down, and there is one just after), so
         * the app can say that a long-press on the selection opens the menu.
         */
        val TAP_SELECTIONS_JS = """
            (function () {
              if (window.__libreonTapSelections) return;
              window.__libreonTapSelections = true;
              const selected = () => {
                const view = app.activeDocument && app.activeDocument.activeView;
                return !!(view && view.hasTextSelection);
              };
              let before = true;
              document.addEventListener('pointerdown', function (e) {
                before = !e.isPrimary || selected();
              }, true);
              document.addEventListener('pointerup', function (e) {
                if (before || e.pointerType !== 'touch') return;
                const t = e.target;
                if (!t || !t.closest || !t.closest('#document-container')) return;
                if (t.closest('button, [role=button], .jsdialog, input, textarea')) return;
                setTimeout(function () {
                  const type = app.map.getDocType();
                  if (app.map.isEditMode() && (type === 'text' || type === 'presentation') && selected()) {
                    window.COOLMessageHandler.postMobileMessage('$TAP_SELECTION');
                  }
                }, 500);
              }, true);
            })();
        """.trimIndent()

        /** Front-end message (made up by [VIEW_TAPS_JS]): a tap on the page itself. */
        const val VIEW_TAP = "LIBREON_VIEWTAP"
        const val VIEW_TAP_SETTLE_MS = 700L

        /**
         * Long-pressing a toolbar button shows what it does in a small label next to it, without
         * pressing it. The names come from the page's own hover tooltips, tidied up (no keyboard
         * shortcuts, plain words), with our own for buttons that have none or an unclear one.
         */
        val BUTTON_TIPS_JS = """
            (function () {
              if (window.__libreonTips) return;
              window.__libreonTips = true;
              const NAMES = {
                'toolbar-mobile-back': 'Done: back to reading',
                'mobile_wizard': 'Format: text, paragraph and styles',
                'insertion_mobile_wizard': 'Insert: picture, table, shape, link and more',
                'comment_wizard': 'Comments',
                'main-menu-btn': 'Menu: document, edit, view and more',
                'showsearchbar': 'Search',
                'fontcolor': 'Text colour',
                'setborderstyle': 'Borders',
                'aligntext': 'Align text',
                'aligntable': 'Align text',
                'defaultnumbering': 'Numbered list',
                'defaultbullet': 'Bulleted list',
                'incrementindent': 'Increase indent',
                'decrementindent': 'Decrease indent',
                'insertrowsbefore': 'Insert row above',
                'insertrowsafter': 'Insert row below',
                'insertcolumnsbefore': 'Insert column before',
                'insertcolumnsafter': 'Insert column after',
                'deleterows': 'Delete row',
                'deletecolumns': 'Delete column',
                'togglemergecells': 'Merge or split cells',
                'mergecells': 'Merge cells',
                'wrapmenu': 'Text wrap around the object',
                'aligncenter': 'Centre',
                'arrangemenu': 'Bring forward or send back',
                'flipvertical': 'Flip vertically',
                'fliphorizontal': 'Flip horizontally',
                'crop': 'Crop',
                'numberformatcurrency': 'Currency format',
                'numberformatpercent': 'Percent format',
                'numberformatdecimal': 'Number format',
                'numberformatdate': 'Date format',
                'wraptext': 'Wrap text in the cell',
                'autosum': 'Sum',
                'insertgraphic': 'Insert picture',
                'inserttable': 'Insert table',
                'insertpage': 'New slide',
                'duplicatepage': 'Duplicate slide',
                'deletepage': 'Delete slide',
                'presentation': 'Start the slide show',
                'transformdialog': 'Position and size',
                'functiondialog': 'Insert a function',
                'sheetlist': 'List of sheets',
                'fullscreen-presentation-toolbar-mobile': 'Start the slide show',
                'fullscreen': 'Start the slide show',
              };
              // By the page's own wording, where one button means different things in Word,
              // Excel and PowerPoint (or its wording is unclear).
              const BY_TEXT = {
                'Character Highlighting Color': 'Highlight colour',
                'Background Color': 'Cell colour',
                'Merge and center or unmerge cells depending on the current toggle state': 'Merge or unmerge cells',
                'Conditional': 'Conditional formatting',
                'Number format standard': 'General number format',
                'Add Decimal Place': 'More decimal places',
                'Delete Decimal Place': 'Fewer decimal places',
                'New Page': 'New slide',
                'Duplicate Page': 'Duplicate slide',
                'Delete Page': 'Delete slide',
              };
              const key = (id) => (id || '').replace(/-button$/, '').replace(/[-_]?(text)?\d*$/, '');
              const tidy = (text) => {
                text = (text || '').replace(/\s*\((Ctrl|Alt|Shift|Cmd)[^)]*\)/g, '').trim();
                // Command names like "InsertRowsBefore" become words.
                if (/^[A-Z][a-z]+([A-Z][a-z]+)+$/.test(text)) {
                  text = text.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase().replace(/^./, (c) => c.toUpperCase());
                }
                // Title Case ("Sort Ascending") becomes sentence case, like the rest.
                if (/^[A-Z][a-z]+( [A-Z][a-z]+)+$/.test(text)) {
                  text = text.charAt(0) + text.slice(1).toLowerCase();
                }
                return text;
              };
              const BUTTON = '[data-cooltip], button[aria-label], button[title], #main-menu-btn, #toolbar-mobile-back';
              const describe = (el) => {
                const box = el.closest('[data-cooltip]') || el;
                const own = tidy((box.dataset && box.dataset.cooltip) || el.getAttribute('aria-label') || el.getAttribute('title'));
                if (BY_TEXT[own]) return BY_TEXT[own];
                for (const id of [box.id, el.id]) {
                  if (NAMES[id]) return NAMES[id];
                  if (NAMES[key(id)]) return NAMES[key(id)];
                }
                return own;
              };
              const inToolbar = (el) => !!(el && el.closest && el.closest(BUTTON) && !el.closest('#document-container, .jsdialog-window, #mobile-wizard-content, [id^=preview-img-part]'));

              // Screen readers (issue #20). Buttons that show only a picture get the same names as
              // their tips; each row of the menu and the Format and Insert panels becomes one
              // button, so exploring by touch finds it (the page builds rows from plain boxes); and
              // pictures and arrows inside buttons are kept out of the way.
              const nameForScreenReaders = () => {
                document.querySelectorAll('.unotoolbutton button, #toolbar-up button, #toolbar-down button').forEach((b) => {
                  if ((b.getAttribute('aria-label') || '').trim()) return;
                  const text = describe(b);
                  if (text) b.setAttribute('aria-label', text);
                });
                document.querySelectorAll('#mobile-wizard-content .ui-header').forEach((row) => {
                  if (row.getAttribute('role')) return;
                  row.setAttribute('role', 'button');
                  row.querySelectorAll('img, .sub-menu-arrow').forEach((i) => i.setAttribute('aria-hidden', 'true'));
                });
                const pencil = document.getElementById('mobile-edit-button-image');
                if (pencil) pencil.setAttribute('aria-hidden', 'true');
              };
              let naming = 0;
              new MutationObserver(() => {
                if (!naming) naming = setTimeout(() => { naming = 0; nameForScreenReaders(); }, 250);
              }).observe(document.body, { childList: true, subtree: true });
              nameForScreenReaders();

              const tip = document.createElement('div');
              tip.id = 'libreon-tip';
              tip.setAttribute('role', 'status');
              tip.style.cssText = 'position:fixed;z-index:100000;max-width:70vw;padding:6px 10px;border-radius:8px;' +
                'background:rgba(32,33,36,.94);color:#fff;font:500 14px/1.3 sans-serif;pointer-events:none;' +
                'box-shadow:0 2px 8px rgba(0,0,0,.3);display:none';
              document.body.appendChild(tip);
              let hideTimer = 0;
              const show = (el, text) => {
                tip.textContent = text;
                tip.style.display = 'block';
                const r = el.getBoundingClientRect();
                const w = tip.offsetWidth, h = tip.offsetHeight;
                const left = Math.max(6, Math.min(innerWidth - w - 6, r.left + r.width / 2 - w / 2));
                // Below buttons in the top half of the screen, above those in the bottom half.
                const top = r.top < innerHeight / 2 ? r.bottom + 8 : r.top - h - 8;
                tip.style.left = left + 'px';
                tip.style.top = Math.max(6, top) + 'px';
                clearTimeout(hideTimer);
              };
              const hideSoon = () => { clearTimeout(hideTimer); hideTimer = setTimeout(() => { tip.style.display = 'none'; }, 1800); };

              let press = null, shown = false, swallowUntil = 0;
              const block = (e) => { e.preventDefault(); e.stopImmediatePropagation(); };
              document.addEventListener('pointerdown', (e) => {
                if (Date.now() < swallowUntil) { block(e); return; }
                if (!e.isPrimary || !inToolbar(e.target)) return;
                const el = e.target.closest(BUTTON);
                const text = describe(el);
                if (!text) return;
                const p = { x: e.clientX, y: e.clientY };
                p.timer = setTimeout(() => { shown = true; show(el, text); }, 450);
                press = p;
              }, true);
              document.addEventListener('pointermove', (e) => {
                if (press && Math.hypot(e.clientX - press.x, e.clientY - press.y) > 12) { clearTimeout(press.timer); press = null; }
              }, true);
              const release = () => {
                if (press) clearTimeout(press.timer);
                press = null;
                if (!shown) return false;
                shown = false;
                // The press only asked what the button does, so the button is not pressed. (While
                // reading, the app turns a long-press into a double-tap; that is swallowed too.)
                swallowUntil = Date.now() + 700;
                hideSoon();
                return true;
              };
              const swallowing = () => shown || Date.now() < swallowUntil;
              document.addEventListener('pointerup', (e) => { if (release() || swallowing()) block(e); }, true);
              document.addEventListener('pointercancel', release, true);
              for (const type of ['click', 'mousedown', 'mouseup', 'touchstart', 'touchend']) {
                document.addEventListener(type, (e) => { if (swallowing()) block(e); }, true);
              }
              document.addEventListener('contextmenu', (e) => { if (inToolbar(e.target)) e.preventDefault(); }, true);
            })();
        """.trimIndent()

        /**
         * The page talks to the engine through its "proxy socket", whose watchdog closes the
         * connection when 4 messages are waiting and nothing has come back for 30 seconds. With
         * the engine inside the app, 30 quiet seconds only means the user was reading: the first
         * thing they then did (usually tapping the pencil) queued a few messages at once, the
         * watchdog fired, and the page showed "The server has been disconnected" until the
         * document was reopened. While the connection is healthy (fewer than 4 messages waiting)
         * its "last heard from" time is kept fresh, so only a genuinely stuck engine (4 or more
         * messages unanswered for 30 seconds) still trips the watchdog.
         */
        val KEEP_CONNECTION_JS = """
            (function () {
              if (window.__libreonKeepConnection) return;
              window.__libreonKeepConnection = true;
              setInterval(function () {
                const s = window.socket;
                if (s && typeof s.lastDataTimestamp === 'number' && s.readyState === 1 && s.msgInflight < 4) {
                  s.lastDataTimestamp = performance.now();
                }
              }, 2000);
            })();
        """.trimIndent()

        /**
         * While editing Word and PowerPoint text, the front-end opens its context menu on a
         * long-press, but Android users long-press to select a word. With nothing selected, a
         * long-press there now selects the word (as a double-tap does); a long-press with text
         * already selected still opens the menu, for cut, copy and paste. Spreadsheets keep the
         * menu, since a long-press there is about the cell.
         */
        val LONG_PRESS_SELECTS_JS = """
            (function install() {
              const c = window.app && app.sectionContainer;
              if (!c) { setTimeout(install, 500); return; }
              if (c.__libreonLongPress) return;
              c.__libreonLongPress = true;
              const menu = c.propagateOnContextMenu;
              let selectedAt = 0;
              c.propagateOnContextMenu = function (section, point, e) {
                // A long-press reaches here twice: from the front-end's own long-press timer (as
                // a "mousemove") and then as the browser's touch "contextmenu".
                const touch = e && (e.type === 'mousemove' || (e.type === 'contextmenu' && e.pointerType === 'touch'));
                if (touch && Date.now() - selectedAt < 1500) {
                  if (e.preventDefault) e.preventDefault();
                  return;
                }
                const type = app.map && app.map.getDocType && app.map.getDocType();
                const editing = app.map && app.map.isEditMode && app.map.isEditMode();
                const view = app.activeDocument && app.activeDocument.activeView;
                if (touch && editing && (type === 'text' || type === 'presentation') && !(view && view.hasTextSelection)) {
                  selectedAt = Date.now();
                  if (e.preventDefault) e.preventDefault();
                  // Lifting the finger ends with a tap, which would clear a selection made now,
                  // so the word is selected just after, with two taps (as a double-tap does).
                  const select = () => setTimeout(() => { this.propagateOnClick(section, point, e); this.propagateOnClick(section, point, e); }, 60);
                  document.addEventListener('touchend', select, { once: true, capture: true });
                  return;
                }
                return menu.apply(this, arguments);
              };
            })();
        """.trimIndent()

        /** Front-end message (made up by [PAGE_JS]): "LIBREON_PAGE <page> <count>". */
        const val PAGE = "LIBREON_PAGE"

        /**
         * Word documents: reports the page that fills most of the screen, and the page count,
         * whenever either changes. (The engine's own page number follows the cursor, not scrolling.)
         * Page and view rectangles are in twips: [x, y, width, height].
         */
        val PAGE_JS = """
            (function () {
              if (window.__libreonPage) return;
              window.__libreonPage = true;
              let last = '';
              setInterval(function () {
                try {
                  const layer = app.map && app.map._docLayer;
                  if (!layer || layer._docType !== 'text') return;
                  const pages = app.file && app.file.writer && app.file.writer.pageRectangleList;
                  const viewed = app.activeDocument && app.activeDocument.activeLayout && app.activeDocument.activeLayout.viewedRectangle;
                  if (!pages || !pages.length || !viewed) return;
                  const v = viewed.toArray ? viewed.toArray() : viewed;
                  const top = v[1], bottom = v[1] + v[3];
                  let best = 0, bestSeen = -Infinity;
                  for (let i = 0; i < pages.length; i++) {
                    const p = pages[i];
                    const seen = Math.min(bottom, p[1] + p[3]) - Math.max(top, p[1]);
                    if (seen > bestSeen) { bestSeen = seen; best = i; }
                  }
                  const now = (best + 1) + ' ' + pages.length;
                  if (now !== last) {
                    last = now;
                    window.COOLMessageHandler.postMobileMessage('$PAGE ' + now);
                  }
                } catch (e) {}
              }, 400);
            })();
        """.trimIndent()

        /** Front-end message (made up by [SCROLLS_JS]), followed by a value of [scrolls]. */
        const val SCROLL = "LIBREON_SCROLL"

        /**
         * Reports how far the user's finger or flick moves the page, so the app can hide its bars
         * while reading on. The position is only read while a gesture is under way; moves by the
         * text cursor, a search or a new window size, and pinches, are left out.
         */
        val SCROLLS_JS = """
            (function () {
              if (window.__libreonScrolls) return;
              window.__libreonScrolls = true;
              const down = new Set();
              let timer = 0, last = null, sent = 0, movedAt = 0, pulledFrom = 0, finger = 0, pinched = false, scrolled = false;
              const post = (value) => window.COOLMessageHandler.postMobileMessage('$SCROLL ' + value);
              const top = () => {
                try { return app.activeDocument.activeLayout.viewedRectangle.pY1 / devicePixelRatio; } catch (e) { return null; }
              };
              const watch = () => {
                const y = top(), now = performance.now();
                if (y !== null && last !== null && y !== last && !pinched) {
                  movedAt = now;
                  pulledFrom = finger;
                  sent += last - y;
                  const whole = Math.trunc(sent);
                  if (whole) { sent -= whole; post(whole); }
                  window.libreonScrolledAt = now; // see patch-front-end.py, 6
                  scrolled = true;
                } else if (down.size === 1 && !pinched && y !== null && y <= 1 && finger - pulledFrom > 24) {
                  pulledFrom = finger;
                  post(${OfficeClient.AT_TOP});
                }
                last = y;
                if (!down.size && now - movedAt > 300) { clearInterval(timer); timer = 0; }
              };
              document.addEventListener('pointerdown', function (e) {
                const t = e.target;
                if (!t || !t.closest || !t.closest('#document-container')) return;
                if (t.closest('#mobile-edit-button, button, [role=button], .jsdialog, .ui-dialog, input, textarea')) return;
                if (!down.size) pinched = scrolled = false;
                down.add(e.pointerId);
                if (down.size > 1) pinched = true;
                finger = pulledFrom = e.clientY;
                movedAt = performance.now();
                sent = 0;
                last = top();
                if (!timer) timer = setInterval(watch, 50);
              }, true);
              document.addEventListener('pointermove', function (e) {
                if (!down.has(e.pointerId)) return;
                finger = e.clientY;
                if (finger < pulledFrom) pulledFrom = finger;
              }, true);
              const up = (e) => {
                if (!down.delete(e.pointerId)) return;
                movedAt = performance.now();
                if (!scrolled) window.libreonScrolledAt = undefined; // a tap: the keyboard may open
              };
              document.addEventListener('pointerup', up, true);
              document.addEventListener('pointercancel', up, true);
            })();
        """.trimIndent()

        /**
         * Reports short, still taps on the document (not its toolbars or buttons), so the app
         * can point out the pencil button while the page is in reading mode.
         */
        val VIEW_TAPS_JS = """
            (function () {
              if (window.__libreonTaps) return;
              window.__libreonTaps = true;
              let down = null;
              document.addEventListener('pointerdown', function (e) {
                down = e.isPrimary ? { x: e.clientX, y: e.clientY, t: e.timeStamp } : null;
              }, true);
              document.addEventListener('pointerup', function (e) {
                const d = down;
                down = null;
                if (!d || !e.isPrimary || e.timeStamp - d.t > 400) return;
                if (Math.abs(e.clientX - d.x) > 12 || Math.abs(e.clientY - d.y) > 12) return;
                const t = e.target;
                if (!t || !t.closest || !t.closest('#document-container')) return;
                if (t.closest('#mobile-edit-button, button, [role=button], .jsdialog, .ui-dialog, input, textarea')) return;
                window.COOLMessageHandler.postMobileMessage('$VIEW_TAP');
              }, true);
            })();
        """.trimIndent()

        /**
         * The page opens links with window.open, which does nothing in a WebView. Pass web,
         * e-mail and phone links to the app instead; anything else is left as it was.
         */
        val OPEN_LINKS_JS = """
            (function () {
              if (window.__libreonLinks) return;
              window.__libreonLinks = true;
              const original = window.open;
              window.open = function (url) {
                if (typeof url === 'string' && /^(https?:|mailto:|tel:)/i.test(url.trim())) {
                  window.COOLMessageHandler.postMobileMessage('$OPEN_LINK ' + url.trim());
                  return null;
                }
                return original.apply(window, arguments);
              };
            })();
        """.trimIndent()

        val ZOOM_BUTTONS_JS = """
            (function install(attempts) {
              const after = document.getElementById('toolbar-mobile-back');
              if (document.getElementById('libreon-zoom')) return;
              // Right after loading, the toolbar or the document model may not be set up yet.
              if (!after || !app.activeDocument || !app.zoomControl) {
                if (attempts > 0) setTimeout(() => install(attempts - 1), 500);
                return;
              }
              try {
              const map = app.map;
              const zoomTo = (level) => app.zoomControl.zoomTo(
                Math.max(map.getMinZoom(), Math.min(map.getMaxZoom(), level)), undefined, false);
              // The largest zoom step at which the page fits the screen width. (The front-end's own
              // fit often lands a step lower.) A spreadsheet has no page width, so it keeps that one.
              const fitWidth = () => {
                const doc = app.activeDocument;
                if (map._docLayer._docType === 'spreadsheet' || !doc.fileSize || !doc.fileSize.pX) {
                  app.dispatcher.dispatch('fitwidthzoom');
                  return;
                }
                const screen = innerWidth * devicePixelRatio + 1;
                const current = map.getZoom();
                let best = map.getMinZoom();
                for (let z = best; z <= map.getMaxZoom(); z++) {
                  if (doc.fileSize.pX * doc.getZoomScale(z, current) <= screen) best = z;
                }
                zoomTo(best);
              };
              const box = document.createElement('div');
              box.id = 'libreon-zoom';
              const iconButton = (icon, label, run) => {
                const button = document.createElement('button');
                button.className = 'libreon-zoom-btn';
                button.title = label;
                button.setAttribute('aria-label', label);
                const img = document.createElement('img');
                img.alt = '';
                app.LOUtil.setImage(img, icon, map);
                button.appendChild(img);
                button.addEventListener('click', (e) => { e.preventDefault(); run(); });
                return button;
              };

              const level = document.createElement('button');
              level.className = 'libreon-zoom-level';
              level.setAttribute('aria-haspopup', 'menu');
              const showLevel = () => {
                level.textContent = app.activeDocument.getZoomPercent() + '%';
                level.setAttribute('aria-label', 'Zoom ' + level.textContent + '. Choose a zoom level');
              };
              map.on('zoomend', showLevel);
              showLevel();

              const menu = document.createElement('div');
              menu.id = 'libreon-zoom-menu';
              menu.setAttribute('role', 'menu');
              menu.hidden = true;
              const item = (text, run) => {
                const b = document.createElement('button');
                b.setAttribute('role', 'menuitem');
                b.textContent = text;
                b.addEventListener('click', (e) => { e.preventDefault(); menu.hidden = true; run(); });
                menu.appendChild(b);
              };
              item('Fit width', fitWidth);
              for (const percent of [50, 100, 150, 200, 400]) {
                item(percent + '%', () => zoomTo(app.activeDocument.getZoomIndex(percent)));
              }
              level.addEventListener('click', (e) => {
                e.preventDefault();
                const r = level.getBoundingClientRect();
                menu.style.left = r.left + 'px';
                menu.style.top = (r.bottom + 4) + 'px';
                menu.hidden = !menu.hidden;
              });
              document.addEventListener('pointerdown', (e) => {
                if (!menu.hidden && !menu.contains(e.target) && !level.contains(e.target)) menu.hidden = true;
              }, true);
              document.body.appendChild(menu);

              box.appendChild(iconButton('lc_zoomout.svg', 'Zoom out', () => zoomTo(map.getZoom() - 1)));
              box.appendChild(level);
              box.appendChild(iconButton('lc_zoomin.svg', 'Zoom in', () => zoomTo(map.getZoom() + 1)));
              after.after(box);
              } catch (e) {
                if (attempts > 0) setTimeout(() => install(attempts - 1), 500);
              }
            })(40)
        """.trimIndent()

        /**
         * A presentation's toolbar gets a Notes button that shows the current slide's speaker notes
         * in a panel under the slides, readable in view mode and editable in edit mode. The
         * front-end only offers that panel on desktops, and drops the request while the document is
         * read-only, so the button asks the engine directly. The engine sends the panel only when
         * its open state changes, and closing it on the page does not tell the engine, so opening
         * always closes first.
         */
        val NOTES_BUTTON_JS = """
            (function install(attempts) {
              if (document.getElementById('libreon-notes')) return;
              if (!document.getElementById('toolbar-up') || !app.map || !app.socket || !app.map._docLayer || !app.LOUtil) {
                if (attempts > 0) setTimeout(() => install(attempts - 1), 500);
                return;
              }
              if (app.map.getDocType() !== 'presentation') return;
              const send = (open) =>
                app.socket.sendMessage('uno .uno:BottomPaneImpress?BottomPaneImpress:bool=' + open);
              const wizard = () => document.getElementById('mobile-wizard');
              const isOpen = () => !!document.getElementById('notesedit') && !!wizard() &&
                getComputedStyle(wizard()).display !== 'none';

              const button = document.createElement('button');
              button.id = 'libreon-notes';
              button.title = 'Speaker notes';
              button.setAttribute('aria-label', 'Speaker notes');
              const img = document.createElement('img');
              img.alt = '';
              app.LOUtil.setImage(img, 'lc_notesmode.svg', app.map);
              button.appendChild(img);
              // The panel would cover the pencil button (which the empty-notes hint points to), so
              // while it is open the pencil moves up to sit just above it.
              let wasOpen = false;
              const showState = () => {
                wasOpen = isOpen();
                button.setAttribute('aria-pressed', String(wasOpen));
                const pencil = document.getElementById('mobile-edit-button');
                if (!pencil) return;
                if (wasOpen && pencil.offsetParent) {
                  const bottom = pencil.offsetParent.getBoundingClientRect().bottom -
                    wizard().getBoundingClientRect().top + 16;
                  pencil.style.setProperty('bottom', Math.round(bottom) + 'px', 'important');
                } else {
                  pencil.style.removeProperty('bottom');
                }
              };
              showState();
              const open = () => {
                send(false);
                setTimeout(() => send(true), 300);
              };
              button.addEventListener('click', (e) => {
                e.preventDefault();
                if (isOpen()) {
                  send(false);
                  app.map.fire('closemobilewizard');
                } else {
                  open();
                }
                setTimeout(showState, 1500);
              });
              // In view mode the top toolbar has room; in edit mode it is full, so the button joins
              // the slide buttons at the bottom (after Full Screen).
              const place = () => {
                if (app.map.isEditMode()) {
                  const after = document.getElementById('fullscreen');
                  if (after && after.nextSibling !== button) after.after(button);
                } else {
                  const top = document.getElementById('toolbar-up');
                  if (top && top.previousSibling !== button) top.before(button);
                }
              };
              // The engine's hint for empty notes says to double-tap, which does nothing in view mode,
              // while in edit mode a single tap is enough.
              const relabel = () => {
                const hint = document.querySelector('#notesedit.ui-editengine-placeholder span');
                if (!hint) return;
                const text = app.map.isEditMode()
                  ? 'Tap here to add notes' : 'Tap the pencil button to add or edit notes';
                if (hint.textContent !== text) hint.textContent = text;
              };
              // Switching between view and edit mode closes the panel; open it again if it was open.
              let wasEditing = app.map.isEditMode();
              const keepOpen = () => {
                const editing = app.map.isEditMode();
                if (editing !== wasEditing && wasOpen && !isOpen()) open();
                wasEditing = editing;
              };
              let pending = 0;
              new MutationObserver(() => {
                relabel();
                clearTimeout(pending);
                pending = setTimeout(() => { keepOpen(); place(); showState(); relabel(); }, 200);
              }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] });
              place();
            })(40)
        """.trimIndent()
    }
}
