// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class TextBackgroundTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private fun ink(name: String) = TextBackground.inkOn(TextBackground.COLORS.first { it.second == name }.first)

    @Test
    fun textStaysReadable() {
        listOf("none", "white", "cream", "light blue", "yellow", "orange").forEach { assertEquals(it, black, ink(it)) }
        listOf("black", "indigo", "purple", "brown").forEach { assertEquals(it, white, ink(it)) }
    }

    @Test
    fun flatPaperGivesItsExactColourDespiteText() {
        val paper = 0xFFF3E9D2.toInt()
        val pixels = IntArray(1000) { if (it % 3 == 0) black + it else paper }
        assertEquals(paper, TextBackground.dominantColor(pixels))
    }

    @Test
    fun scannedPaperGivesItsAverageShade() {
        // Paper around (238, 226, 200), which straddles a step of 16, with a fifth of it ink.
        val random = java.util.Random(1)
        fun around(v: Int) = v + random.nextInt(13) - 6
        val pixels = IntArray(5000) {
            if (it % 5 == 0) 0xFF202020.toInt() else (0xFF shl 24) or (around(238) shl 16) or (around(226) shl 8) or around(200)
        }
        val found = TextBackground.dominantColor(pixels)!!
        listOf(16 to 238, 8 to 226, 0 to 200).forEach { (shift, v) -> assertEquals(v.toFloat(), (found shr shift and 0xFF).toFloat(), 2f) }
        assertEquals(0xFF, found ushr 24)
    }

    @Test
    fun everyColourHasItsOwnNameAndIsOpaque() {
        val colors = TextBackground.COLORS
        assertEquals(colors.size, colors.map { it.first }.toSet().size)
        assertEquals(colors.size, colors.map { it.second }.toSet().size)
        colors.mapNotNull { it.first }.forEach { assertEquals(0xFF, it ushr 24) }
    }
}
