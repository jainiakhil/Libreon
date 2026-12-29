// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.office

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.view.InputDevice
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import android.view.SurfaceControlViewHost.SurfacePackage
import androidx.core.os.BundleCompat
import android.view.SurfaceView
import android.view.View
import dev.offlineoffice.office.OfficeProtocol as P
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The app-process side of one Office document. Starts a fresh `:office` process
 * ([OfficeService]) for the document, shows its page in a [SurfaceView] of ours, and ends
 * that process on [close]. Call everything on the main thread.
 */
class OfficeClient(context: Context) {

    sealed interface State {
        data object Loading : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val incoming = Messenger(Handler(Looper.getMainLooper()) { onMessage(it); true })

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The engine's modified flag: set by the first edit, cleared by any save. */
    private val _modified = MutableStateFlow(false)
    val modified: StateFlow<Boolean> = _modified.asStateFlow()

    /** The user pressed Save inside the document page. */
    private val _saveRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val saveRequests: SharedFlow<Unit> = _saveRequests.asSharedFlow()

    /** Links the user chose to open from the document; see [OfficeDocument.linkRequests]. */
    private val _linkRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val linkRequests: SharedFlow<String> = _linkRequests.asSharedFlow()

    /** Taps on the page of an editable document in reading mode; see [OfficeDocument.viewTaps]. */
    private val _viewTaps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val viewTaps: SharedFlow<Unit> = _viewTaps.asSharedFlow()

    /** A double-tap or long-press selected text while editing; see [OfficeDocument.tapSelections]. */
    private val _tapSelections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val tapSelections: SharedFlow<Unit> = _tapSelections.asSharedFlow()

    /** The user's own scrolling of the page, in dp, or [AT_TOP]; see [OfficeDocument.scrolls]. */
    private val _scrolls = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val scrolls: SharedFlow<Int> = _scrolls.asSharedFlow()

    /** The page is in edit mode, not reading mode. */
    private val _editing = MutableStateFlow(false)
    val editing: StateFlow<Boolean> = _editing.asStateFlow()

    /** Writer's live word count line, e.g. "Selected: 3 of 1,204 words, 17 of 6,880 characters". */
    private val _wordCount = MutableStateFlow<String?>(null)
    val wordCount: StateFlow<String?> = _wordCount.asStateFlow()

    /** Word only: the page mostly on screen (from 1) and the page count. */
    private val _page = MutableStateFlow<Pair<Int, Int>?>(null)
    val page: StateFlow<Pair<Int, Int>?> = _page.asStateFlow()

    /** Match counts of [find] with `all` (0: no match). */
    private val _found = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val found: SharedFlow<Int> = _found.asSharedFlow()

    private var service: Messenger? = null
    private var binder: IBinder? = null
    private var bound = false
    private var closing = false
    private var pid = 0
    private val connected = CompletableDeferred<Unit>()
    private val opened = CompletableDeferred<Unit>()
    private val died = CompletableDeferred<Unit>()
    private var surfaceView: SurfaceView? = null
    private var relay: KeyboardRelay? = null
    private var nextSaveId = 0
    private val saves = mutableMapOf<Int, CompletableDeferred<String?>>()
    private val selections = mutableMapOf<Int, CompletableDeferred<String?>>()

    private val death = IBinder.DeathRecipient { main.post(::onDeath) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            // A service restarted after a crash is empty; onDeath has already reported it.
            if (binder != null) return
            binder = service
            service.linkToDeath(death, 0)
            this@OfficeClient.service = Messenger(service)
            connected.complete(Unit)
        }

        override fun onServiceDisconnected(name: ComponentName) = Unit
    }

    /** Starts the engine process and begins loading [file], which the engine edits in place. */
    suspend fun open(file: File, darkTheme: Boolean, readOnly: Boolean = false) = withContext(Dispatchers.Main) {
        bound = app.bindService(Intent(app, OfficeService::class.java), connection, Context.BIND_AUTO_CREATE)
        if (!bound) throw IOException(app.getString(R.string.office_error_engine_start))
        withTimeout(START_TIMEOUT_MS) { connected.await() }
        send(P.OPEN, data = Bundle().apply {
            putString(P.KEY_PATH, file.absolutePath)
            putBoolean(P.KEY_DARK, darkTheme)
            putBoolean(P.KEY_READ_ONLY, readOnly)
        })
        withTimeout(START_TIMEOUT_MS) { opened.await() }
    }

    /**
     * On Android 12, a view to place next to the page's surface (any size, it draws nothing) that
     * takes the on-screen keyboard for the page; null where the page can have the keyboard itself.
     * See [KeyboardRelay] (issue #33).
     */
    fun keyboardRelay(context: Context): View? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || hasHardwareKeyboard(context)) return null
        return KeyboardRelay(context, object : KeyboardRelay.Sink {
            override fun text(text: String) = send(P.IME_TEXT, data = Bundle().apply { putString(P.KEY_MESSAGE, text) })
            override fun delete(count: Int) = send(P.IME_DELETE, count)
            override fun key(name: String, modifiers: Int) = send(P.IME_KEY, modifiers, data = Bundle().apply { putString(P.KEY_MESSAGE, name) })
        }).also { relay = it }
    }

    /** Shows the page in [view]; call once its surface exists. */
    fun attach(view: SurfaceView) {
        surfaceView = view
        send(P.ATTACH, view.width, view.height, Bundle().apply {
            putBinder(P.KEY_HOST_TOKEN, view.hostToken)
            putInt(P.KEY_DISPLAY, view.display.displayId)
            putBoolean(P.KEY_KEYBOARD, hasHardwareKeyboard(view.context))
            putBoolean(P.KEY_RELAY, relay?.isAttachedToWindow == true)
        })
    }

    /**
     * Gives the page keyboard focus. The page is a window of the engine process embedded in our
     * surface; up to Android 13, Android gives such a window focus only when the view hosting it
     * is focused (tapping it does nothing), and without focus the keyboard never shows (issue #27).
     * Android 14 and later also focus it on a tap.
     *
     * The window gets focus only when the view's focus changes, so a view that is already focused
     * (before the page's surface arrived, or after a tap on the app's own bars took window focus
     * back) is unfocused and focused again on Android 13 and older, but only while our own window
     * has window focus, which means the page doesn't.
     */
    private fun focusSurface() {
        val view = surfaceView ?: return
        // The relay has the keyboard; focusing the page would take the keyboard from it.
        if (relay?.isAttachedToWindow == true) return
        // Leave focus with a text field of the app's own, such as the find bar.
        val focused = view.rootView.findFocus()
        if (focused != null && focused !== view && focused.onCheckIsTextEditor()) return
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        if (!view.isFocused) {
            view.requestFocus()
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && view.hasWindowFocus()) {
            // While the page has focus our window doesn't, and then the toggle would only take
            // focus away from the page: the keyboard hid and came back, and the layout jumped,
            // each time the page asked for the keyboard while typing (issue #32).
            // Not again within moments, in case the page asks for the keyboard as it regains focus.
            val now = SystemClock.uptimeMillis()
            if (now - lastRefocus < REFOCUS_GAP_MS) return
            lastRefocus = now
            view.clearFocus()
            view.requestFocus()
        }
    }

    private var lastRefocus = 0L

    fun resize(view: SurfaceView, width: Int, height: Int) {
        if (view === surfaceView) send(P.RESIZE, width, height)
    }

    /** Follows a change of the system theme. */
    fun setDarkTheme(dark: Boolean) = send(P.THEME, if (dark) 1 else 0)

    fun detach(view: SurfaceView) {
        if (view !== surfaceView) return
        surfaceView = null
        relay?.hide()
        send(P.DETACH)
    }

    /** Has the engine save the document file, in its own format. */
    suspend fun save() = withContext(Dispatchers.Main) {
        val id = ++nextSaveId
        val result = CompletableDeferred<String?>()
        saves[id] = result
        try {
            send(P.SAVE, id)
            withTimeout(SAVE_TIMEOUT_MS) { result.await() }?.let { throw IOException(it) }
        } finally {
            saves.remove(id)
        }
    }

    /**
     * Finds [query] in the document, scrolling to and selecting the next (or previous) match.
     * With [all], every match is highlighted and the count is reported through [found].
     */
    fun find(query: String, backward: Boolean = false, all: Boolean = false) {
        val flags = (if (backward) P.FIND_BACKWARD else 0) or (if (all) P.FIND_ALL else 0)
        send(P.FIND, flags, data = Bundle().apply { putString(P.KEY_QUERY, query) })
    }

    fun clearFind() = send(P.FIND_CLEAR)

    /** The current selection as plain text ("" when nothing is selected). */
    suspend fun selectedText(): String = withContext(Dispatchers.Main) {
        val id = ++nextSaveId
        val result = CompletableDeferred<String?>()
        selections[id] = result
        try {
            send(P.GET_SELECTION, id)
            withTimeout(SELECTION_TIMEOUT_MS) { result.await() } ?: throw IOException(app.getString(R.string.office_error_selection_unreadable))
        } finally {
            selections.remove(id)
        }
    }

    /** Has the engine write the document, with any unsaved edits, to [target], as a PDF or (for a .csv) as CSV. */
    suspend fun export(target: File) = withContext(Dispatchers.Main) {
        val id = ++nextSaveId
        val result = CompletableDeferred<String?>()
        saves[id] = result
        try {
            send(P.EXPORT, id, data = Bundle().apply { putString(P.KEY_PATH, target.absolutePath) })
            withTimeout(SAVE_TIMEOUT_MS) { result.await() }?.let { throw IOException(it) }
        } finally {
            saves.remove(id)
        }
    }

    /** Ends the engine process. Unsaved edits in it are lost; checkpoint first. */
    suspend fun close() = withContext(Dispatchers.Main) {
        if (closing) return@withContext
        closing = true
        surfaceView = null
        relay = null
        if (bound) runCatching { app.unbindService(connection) }
        bound = false
        if (pid > 0) Process.killProcess(pid)
        if (binder != null) withTimeoutOrNull(EXIT_TIMEOUT_MS) { died.await() }
    }

    private fun onMessage(msg: Message) {
        when (msg.what) {
            P.OPENED -> {
                pid = msg.arg1
                opened.complete(Unit)
            }
            P.SURFACE -> {
                // BundleCompat: Bundle.getParcelable(key, Class) only exists on Android 13+ (issue #15).
                val surface = BundleCompat.getParcelable(msg.data, P.KEY_SURFACE, SurfacePackage::class.java) ?: return
                surfaceView?.setChildSurfacePackage(surface)
                focusSurface()
            }
            P.FOCUS -> focusSurface()
            P.IME_SHOW -> relay?.takeIf { it.isAttachedToWindow }?.show(userAsked = msg.arg1 == 1)
            P.IME_HIDE -> relay?.hide()
            P.IME_RESET -> relay?.reset()
            P.STATE -> _state.value = when (msg.arg1) {
                P.STATE_READY -> State.Ready
                P.STATE_FAILED -> State.Failed(msg.data.getString(P.KEY_MESSAGE) ?: app.getString(R.string.office_error_open_failed))
                else -> State.Loading
            }
            P.MODIFIED -> _modified.value = msg.arg1 == 1
            P.SAVE_REQUESTED -> _saveRequests.tryEmit(Unit)
            P.SAVED, P.EXPORTED -> saves[msg.arg1]?.complete(msg.peekData()?.getString(P.KEY_MESSAGE))
            P.FOUND -> _found.tryEmit(msg.arg1)
            P.OPEN_LINK -> msg.data.getString(P.KEY_MESSAGE)?.let { _linkRequests.tryEmit(it) }
            P.VIEW_TAP -> _viewTaps.tryEmit(Unit)
            P.SCROLLED -> _scrolls.tryEmit(msg.arg1)
            P.EDITING -> _editing.value = msg.arg1 == 1
            P.TAP_SELECTION -> _tapSelections.tryEmit(Unit)
            P.WORD_COUNT -> _wordCount.value = msg.data.getString(P.KEY_MESSAGE)
            P.PAGE -> _page.value = msg.arg1 to msg.data.getInt(P.KEY_PAGES)
            P.SELECTION -> selections[msg.arg1]?.complete(msg.peekData()?.getString(P.KEY_MESSAGE))
        }
    }

    private fun onDeath() {
        died.complete(Unit)
        if (closing) return
        _state.value = State.Failed(app.getString(R.string.office_error_engine_stopped_unexpectedly))
        val stopped = app.getString(R.string.office_error_engine_stopped)
        saves.values.forEach { it.complete(stopped) }
        selections.values.forEach { it.complete(null) }
        opened.completeExceptionally(IOException(stopped))
        if (bound) runCatching { app.unbindService(connection) }
        bound = false
    }

    private fun send(what: Int, arg1: Int = 0, arg2: Int = 0, data: Bundle? = null) {
        val target = service ?: return
        val msg = Message.obtain(null, what, arg1, arg2)
        msg.replyTo = incoming
        data?.let { msg.data = it }
        runCatching { target.send(msg) }
    }

    companion object {
        /** In [scrolls]: a finger pulls down a page with nothing left above. */
        const val AT_TOP = Int.MAX_VALUE
        private const val REFOCUS_GAP_MS = 500L
        private const val START_TIMEOUT_MS = 20_000L
        private const val SAVE_TIMEOUT_MS = 130_000L
        private const val SELECTION_TIMEOUT_MS = 15_000L
        private const val EXIT_TIMEOUT_MS = 5_000L
    }
}

/**
 * A physical keyboard (Bluetooth or USB) is connected, so the page need not ask for the
 * on-screen one. The configuration alone is not enough: some phones (and the emulator) report
 * a built-in "keyboard" while the on-screen keyboard is the only one, and the page then never
 * brings it up (issue #14). Connecting or removing a keyboard recreates the activity, which
 * attaches again with a fresh answer.
 */
internal fun hasHardwareKeyboard(context: Context): Boolean {
    val configuration = context.resources.configuration
    if (configuration.keyboard != Configuration.KEYBOARD_QWERTY ||
        configuration.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_NO
    ) return false
    val input = context.getSystemService(InputManager::class.java) ?: return false
    return input.inputDeviceIds.any { id ->
        val device = input.getInputDevice(id) ?: return@any false
        device.isExternal && !device.isVirtual &&
            device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
            device.supportsSource(InputDevice.SOURCE_KEYBOARD)
    }
}
