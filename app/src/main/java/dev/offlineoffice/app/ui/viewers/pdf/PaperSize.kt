// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import dev.offlineoffice.pdf.PageSize
import kotlin.math.abs

/** Standard paper sizes in points (1/72 inch), portrait. */
enum class PaperSize(val label: String, val detail: String, val width: Float, val height: Float) {
    A3("A3", "297 × 420 mm", mm(297f), mm(420f)),
    A4("A4", "210 × 297 mm", mm(210f), mm(297f)),
    A5("A5", "148 × 210 mm", mm(148f), mm(210f)),
    LETTER("Letter", "8.5 × 11 in", 612f, 792f),
    LEGAL("Legal", "8.5 × 14 in", 612f, 1008f),
}

enum class PaperOrientation(val label: String) {
    KEEP("Same as each page"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

object PageResize {
    /** The size [page] gets on [paper]. A square page counts as portrait. */
    fun target(page: PageSize, paper: PaperSize, orientation: PaperOrientation): PageSize {
        val landscape = when (orientation) {
            PaperOrientation.KEEP -> page.width > page.height
            PaperOrientation.PORTRAIT -> false
            PaperOrientation.LANDSCAPE -> true
        }
        return if (landscape) PageSize(paper.height, paper.width) else PageSize(paper.width, paper.height)
    }

    /** New sizes for those of [pages] (indices into [sizes]) that are not already that size. */
    fun plan(sizes: List<PageSize>, pages: List<Int>, paper: PaperSize, orientation: PaperOrientation): Map<Int, PageSize> =
        pages.associateWith { target(sizes[it], paper, orientation) }
            .filter { (index, to) -> !same(sizes[index], to) }

    // Programs round paper sizes differently (A4 as 595 x 842, for example).
    private fun same(a: PageSize, b: PageSize) = abs(a.width - b.width) < 1f && abs(a.height - b.height) < 1f
}

private fun mm(value: Float) = value * 72f / 25.4f
