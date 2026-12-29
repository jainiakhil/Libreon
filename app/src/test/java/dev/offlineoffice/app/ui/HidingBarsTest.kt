// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidingBarsTest {
    private var time = 0L
    private val bars = HidingBars(50f) { time }

    private fun scroll(consumed: Float, left: Float = 0f) {
        time += 16
        assertEquals(Offset.Zero, bars.onPostScroll(Offset(0f, consumed), Offset(0f, left), NestedScrollSource.UserInput))
    }

    @Test fun hidesOnReadingOnAndReturnsOnScrollingUp() {
        repeat(3) { scroll(-20f) }
        assertTrue(bars.hidden)
        time += 1000
        repeat(3) { scroll(20f) }
        assertFalse(bars.hidden)
    }

    @Test fun smallMovesBackAndForthDoNothing() {
        repeat(20) { scroll(-30f); scroll(30f) }
        assertFalse(bars.hidden)
    }

    @Test fun movementWhileTheBarsMoveDoesNotBounceThem() {
        scroll(-60f)
        repeat(5) { scroll(60f) }
        assertTrue(bars.hidden)
    }

    @Test fun anOfficePageHasLongerToSettle() {
        val office = HidingBars(50f, settleMs = 600) { time }
        office.scrolled(-60f)
        assertTrue(office.hidden)
        time += 500
        office.scrolled(60f)
        assertTrue(office.hidden)
        time += 200
        office.scrolled(60f)
        assertFalse(office.hidden)
    }

    @Test fun pullingDownAtTheTopAlwaysBringsThemBack() {
        scroll(-60f)
        scroll(0f, left = 5f)
        assertFalse(bars.hidden)
    }
}
