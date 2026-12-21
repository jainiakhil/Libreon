// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import dev.offlineoffice.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageResizeTest {
    private val letter = PageSize(612f, 792f)
    private val slide = PageSize(960f, 540f)

    @Test fun a4InPoints() {
        assertEquals(595.28f, PaperSize.A4.width, 0.01f)
        assertEquals(841.89f, PaperSize.A4.height, 0.01f)
    }

    @Test fun keepsEachPagesOrientation() {
        assertEquals(PageSize(PaperSize.A4.width, PaperSize.A4.height), PageResize.target(letter, PaperSize.A4, PaperOrientation.KEEP))
        assertEquals(PageSize(PaperSize.A4.height, PaperSize.A4.width), PageResize.target(slide, PaperSize.A4, PaperOrientation.KEEP))
    }

    @Test fun forcedOrientation() {
        assertEquals(PageSize(612f, 792f), PageResize.target(slide, PaperSize.LETTER, PaperOrientation.PORTRAIT))
        assertEquals(PageSize(792f, 612f), PageResize.target(letter, PaperSize.LETTER, PaperOrientation.LANDSCAPE))
    }

    @Test fun skipsPagesAlreadyThatSize() {
        val sizes = listOf(PageSize(595f, 842f), letter, slide)
        assertEquals(setOf(1), PageResize.plan(sizes, listOf(0, 1), PaperSize.A4, PaperOrientation.KEEP).keys)
        assertTrue(PageResize.plan(sizes, listOf(0), PaperSize.A4, PaperOrientation.PORTRAIT).isEmpty())
        assertEquals(setOf(0, 1, 2), PageResize.plan(sizes, listOf(0, 1, 2), PaperSize.A4, PaperOrientation.LANDSCAPE).keys)
    }
}
