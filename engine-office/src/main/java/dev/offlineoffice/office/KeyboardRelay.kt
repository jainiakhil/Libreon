// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.office

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/**
 * Takes the on-screen keyboard for the page on Android 12, and passes what is typed on to it.
 *
 * The page is a window of the engine process embedded in the app's. Android 12 serves the
 * keyboard only to the process of the app's own focused window, so the page's requests for it
 * are refused however its focus is set (issue #33); Android 13 serves embedded windows too.
 * This invisible view of the app's own takes the keyboard instead. It keeps what the keyboard
 * typed since the last [reset] (the page's text cursor is at its end), and after every change
 * sends the difference: characters to delete before the cursor, then text to type.
 */
@SuppressLint("ViewConstructor")
internal class KeyboardRelay(context: Context, private val sink: Sink) : View(context) {

    interface Sink {
        fun text(text: String)
        /** Deletes [count] characters (code points) before the cursor. */
        fun delete(count: Int)
        /** A key from the front-end's `UNOKey` table, with [modifiers] ([SHIFT], [CTRL], [ALT]). */
        fun key(name: String, modifiers: Int)
    }

    private val imm = context.getSystemService(InputMethodManager::class.java)

    /** What the keyboard typed since the last reset, as the keyboard sees it. */
    private val buffer = SpannableStringBuilder()

    /** The part of [buffer] the page already has. */
    private var sent = ""

    /**
     * Stands in for the document's text before [buffer], which the keyboard can't see: a new
     * line where a paragraph starts, the end of a sentence, or after a touch moved the cursor
     * somewhere unknown a comma, punctuation that is no part of a word and no space the
     * keyboard may change. Only after a new line or a sentence does the keyboard capitalise:
     * Gboard capitalises after a touch whatever the text before, unless capitals are off.
     */
    private var before = "\n"

    /** Editing is on, so the keyboard may be shown. */
    private var active = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onCheckIsTextEditor() = active

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!active) return null
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or (if (before == UNKNOWN) 0 else InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_ACTION_NONE
        Selection.setSelection(buffer, buffer.length)
        outAttrs.initialSelStart = buffer.length
        outAttrs.initialSelEnd = buffer.length
        return Connection()
    }

    /** Shows the keyboard. [userAsked] is for the keyboard button, which Android honours more readily. */
    fun show(userAsked: Boolean) {
        val restart = !active
        active = true
        if (!hasFocus()) requestFocus()
        if (restart) imm?.restartInput(this)
        val flags = if (userAsked) 0 else InputMethodManager.SHOW_IMPLICIT
        imm?.showSoftInput(this, flags)
        // Focus (and with it the keyboard connection) can take a moment to arrive.
        postDelayed({ if (active && hasFocus()) imm?.showSoftInput(this, flags) }, RETRY_MS)
    }

    fun hide() {
        if (!active) return
        active = false
        reset()
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    /** The cursor may have moved (the page was touched): start afresh from it. */
    fun reset() = restart(UNKNOWN)

    private fun restart(context: String) {
        before = context
        sent = ""
        buffer.clear()
        Selection.setSelection(buffer, 0)
        if (hasFocus()) imm?.restartInput(this)
    }

    /** Sends the page what changed in [buffer] since the last call. */
    private fun sync() {
        val now = buffer.toString()
        if (now == sent) return
        var common = 0
        val max = minOf(now.length, sent.length)
        while (common < max && now[common] == sent[common]) common++
        if (common > 0 && Character.isHighSurrogate(sent[common - 1])) common--
        val removed = sent.codePointCount(common, sent.length)
        if (removed > 0) sink.delete(removed)
        val added = now.substring(common)
        if (added.isNotEmpty()) sink.text(added)
        sent = now
        // A new line starts a new paragraph; and keep the buffer small.
        // Start afresh after a new line or a sentence, so the keyboard capitalises the next one,
        // and keep the buffer small.
        val context = when {
            now.endsWith('\n') -> "\n"
            SENTENCE_END.containsMatchIn(now) -> ". "
            now.length > MAX_BUFFER && now.last().isWhitespace() -> UNKNOWN
            else -> null
        }
        if (context != null) post { if (sent == now) restart(context) }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!active) return super.onKeyDown(keyCode, event)
        val modifiers = (if (event.isShiftPressed) SHIFT else 0) or
            (if (event.isCtrlPressed) CTRL else 0) or (if (event.isAltPressed) ALT else 0)
        when (keyCode) {
            KeyEvent.KEYCODE_DEL -> {
                if (buffer.isNotEmpty() && modifiers == 0) {
                    val end = buffer.length
                    buffer.delete(Character.offsetByCodePoints(buffer, end, -1), end)
                    Selection.setSelection(buffer, buffer.length)
                    sync()
                } else if (modifiers == 0) {
                    sink.delete(1)
                } else {
                    reset()
                    sink.key("BACKSPACE", modifiers)
                }
                return true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (modifiers == 0) commit("\n") else sink.key("RETURN", modifiers)
                return true
            }
        }
        KEYS[keyCode]?.let { name ->
            reset()
            sink.key(name, modifiers)
            return true
        }
        val char = event.unicodeChar
        if (char != 0 && modifiers and (CTRL or ALT) == 0) {
            commit(String(Character.toChars(char)))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun commit(text: String) {
        buffer.append(text)
        Selection.setSelection(buffer, buffer.length)
        sync()
    }

    private inner class Connection : BaseInputConnection(this@KeyboardRelay, true) {
        override fun getEditable() = buffer

        override fun commitText(text: CharSequence?, newCursorPosition: Int) = super.commitText(text, newCursorPosition).also { atEnd(); sync() }

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int) = super.setComposingText(text, newCursorPosition).also { atEnd(); sync() }

        override fun finishComposingText() = super.finishComposingText().also { sync() }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            // More than the keyboard typed here: the rest is in the document.
            val typed = Selection.getSelectionStart(buffer).coerceAtLeast(0)
            val beyond = (beforeLength - typed).coerceAtLeast(0)
            super.deleteSurroundingText(beforeLength.coerceAtMost(typed), 0)
            sync()
            if (beyond > 0) sink.delete(beyond)
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            val start = Selection.getSelectionStart(buffer).coerceAtLeast(0)
            val inBuffer = buffer.toString().codePointCount(0, start)
            val beyond = (beforeLength - inBuffer).coerceAtLeast(0)
            super.deleteSurroundingTextInCodePoints(beforeLength.coerceAtMost(inBuffer), 0)
            sync()
            if (beyond > 0) sink.delete(beyond)
            return true
        }

        override fun setSelection(start: Int, end: Int): Boolean {
            // The keyboard moved the cursor (a swipe on the space bar): move the page's cursor.
            val at = buffer.length
            if (start != end || start == at) return true
            val name = if (start < at) "LEFT" else "RIGHT"
            val steps = if (start < at) buffer.toString().codePointCount(start.coerceAtLeast(0), at) else start - at
            reset()
            repeat(steps.coerceAtMost(MAX_BUFFER)) { sink.key(name, 0) }
            return true
        }

        override fun getCursorCapsMode(reqModes: Int): Int =
            TextUtils.getCapsMode(before + buffer, before.length + buffer.length, reqModes)

        override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence {
            val text = before + buffer.subSequence(0, Selection.getSelectionStart(buffer).coerceIn(0, buffer.length))
            return text.substring((text.length - length).coerceAtLeast(0))
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            commit("\n")
            return true
        }

        /** The page's cursor is at the end of what was typed, so keep the keyboard's there too. */
        private fun atEnd() {
            if (getComposingSpanEnd(buffer) < 0 || getComposingSpanEnd(buffer) == buffer.length) {
                Selection.setSelection(buffer, buffer.length)
            }
        }
    }

    companion object {
        const val SHIFT = 1
        const val CTRL = 2
        const val ALT = 4
        private const val RETRY_MS = 300L
        private const val MAX_BUFFER = 64
        private const val UNKNOWN = ","
        private val SENTENCE_END = Regex("[.!?] $")

        private val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_LEFT to "LEFT",
            KeyEvent.KEYCODE_DPAD_RIGHT to "RIGHT",
            KeyEvent.KEYCODE_DPAD_UP to "UP",
            KeyEvent.KEYCODE_DPAD_DOWN to "DOWN",
            KeyEvent.KEYCODE_MOVE_HOME to "HOME",
            KeyEvent.KEYCODE_MOVE_END to "END",
            KeyEvent.KEYCODE_PAGE_UP to "PAGEUP",
            KeyEvent.KEYCODE_PAGE_DOWN to "PAGEDOWN",
            KeyEvent.KEYCODE_TAB to "TAB",
            KeyEvent.KEYCODE_FORWARD_DEL to "DELETE",
            KeyEvent.KEYCODE_ESCAPE to "ESCAPE",
        )
    }
}
