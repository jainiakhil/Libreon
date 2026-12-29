// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource

/**
 * Hides the bars while reading on and brings them back on scrolling up (issue #37). Only watches:
 * the document scrolls exactly as it would otherwise. [distance] is how far a scroll goes, in
 * pixels, before the bars react.
 */
class HidingBars(private val distance: Float, private val now: () -> Long = SystemClock::uptimeMillis) : NestedScrollConnection {
    var hidden by mutableStateOf(false)
        private set
    private var travelled = 0f
    private var changedAt = Long.MIN_VALUE / 2

    fun show() = set(false)

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // Dragging down with nothing left above: the way back for a page that no longer scrolls.
        if (available.y > 0f) {
            show()
            return Offset.Zero
        }
        // The bars moving also moves the page: leave that out.
        if (now() - changedAt < SETTLE_MS) return Offset.Zero
        val step = consumed.y
        if (step == 0f) return Offset.Zero
        if (step * travelled < 0f) travelled = 0f
        travelled += step
        if (travelled < -distance) set(true) else if (travelled > distance) set(false)
        return Offset.Zero
    }

    private fun set(value: Boolean) {
        travelled = 0f
        if (hidden == value) return
        hidden = value
        changedAt = now()
    }

    private companion object {
        const val SETTLE_MS = 300L
    }
}

/** True while the bars are away because the user is reading on; viewers hide their own toolbars too. */
val LocalBarsHidden = staticCompositionLocalOf { false }
