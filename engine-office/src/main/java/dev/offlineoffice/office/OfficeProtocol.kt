// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.office

/** Messages between [OfficeClient] (app process) and [OfficeService] (`:office` process). */
internal object OfficeProtocol {
    // Client to service
    /** Data: [KEY_PATH], [KEY_DARK], [KEY_READ_ONLY]. `replyTo` receives every service message. */
    const val OPEN = 1
    /** Data: [KEY_HOST_TOKEN], [KEY_DISPLAY], [KEY_KEYBOARD], [KEY_RELAY]; arg1/arg2: width/height. */
    const val ATTACH = 2
    /** arg1/arg2: width/height. */
    const val RESIZE = 3
    const val DETACH = 4
    /** arg1: request id. */
    const val SAVE = 5
    /** arg1: 1 for the dark theme. */
    const val THEME = 6
    /** Data: [KEY_QUERY]; arg1: [FIND_BACKWARD] and/or [FIND_ALL] flags. */
    const val FIND = 7
    const val FIND_CLEAR = 8
    /** arg1: request id. */
    const val GET_SELECTION = 9
    /** Data: [KEY_PATH], the PDF or CSV file to write; arg1: request id. */
    const val EXPORT = 11
    /** Keyboard relay (see [KeyboardRelay]): data: [KEY_MESSAGE], text typed at the cursor. */
    const val IME_TEXT = 12
    /** Keyboard relay: arg1: characters to delete before the cursor. */
    const val IME_DELETE = 13
    /** Keyboard relay: data: [KEY_MESSAGE], the name of a key in the front-end's `UNOKey` table; arg1: [KeyboardRelay] modifier flags. */
    const val IME_KEY = 14

    // Service to client
    /** arg1: the service's pid. */
    const val OPENED = 101
    /** Data: [KEY_SURFACE]. */
    const val SURFACE = 102
    /** arg1: [STATE_LOADING], [STATE_READY] or [STATE_FAILED]; data: [KEY_MESSAGE] when failed. */
    const val STATE = 103
    /** arg1: 1 when modified. */
    const val MODIFIED = 104
    const val SAVE_REQUESTED = 105
    /** arg1: request id; data: [KEY_MESSAGE] when the save failed. */
    const val SAVED = 106
    /** arg1: number of matches of a find-all (0: none). */
    const val FOUND = 107
    /** Data: [KEY_MESSAGE], Writer's word count line. */
    const val WORD_COUNT = 108
    /** arg1: request id; data: [KEY_MESSAGE], the selected text (absent on failure). */
    const val SELECTION = 109
    /** arg1: request id; data: [KEY_MESSAGE] when the export failed. */
    const val EXPORTED = 110
    /** Data: [KEY_MESSAGE], a web, e-mail or phone link the user chose to open. */
    const val OPEN_LINK = 111
    /** The user tapped the page while an editable document is in reading mode. */
    const val VIEW_TAP = 112
    /** arg1: the page mostly on screen (from 1); data: [KEY_PAGES], the page count. Word only. */
    const val PAGE = 113
    /** A double-tap or long-press selected text while editing. */
    const val TAP_SELECTION = 114
    /** The page wants keyboard focus: the app focuses the surface that shows it (see [OfficeDocument.focusRequests]). */
    const val FOCUS = 115
    /** Keyboard relay: the page wants the on-screen keyboard; arg1: 1 when the user asked for it (the keyboard button). */
    const val IME_SHOW = 116
    /** Keyboard relay: editing ended, so the keyboard can go. */
    const val IME_HIDE = 117
    /** Keyboard relay: the user touched the page, so the text cursor may have moved. */
    const val IME_RESET = 118
    /** The user scrolled the page; arg1: see [OfficeDocument.scrolls]. */
    const val SCROLLED = 119
    /** arg1: 1 while the page is in edit mode, 0 in reading mode. */
    const val EDITING = 120

    const val FIND_BACKWARD = 1
    const val FIND_ALL = 2
    const val STATE_LOADING = 0
    const val STATE_READY = 1
    const val STATE_FAILED = 2

    const val KEY_PATH = "path"
    const val KEY_DARK = "dark"
    const val KEY_READ_ONLY = "readOnly"
    const val KEY_QUERY = "query"
    const val KEY_HOST_TOKEN = "hostToken"
    const val KEY_DISPLAY = "display"
    const val KEY_KEYBOARD = "keyboard"
    /** The app relays the on-screen keyboard's typing (Android 12, see [KeyboardRelay]). */
    const val KEY_RELAY = "relay"
    const val KEY_SURFACE = "surface"
    const val KEY_MESSAGE = "message"
    const val KEY_PAGES = "pages"
}
