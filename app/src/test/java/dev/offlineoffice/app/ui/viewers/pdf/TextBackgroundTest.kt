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
    fun everyColourHasItsOwnNameAndIsOpaque() {
        val colors = TextBackground.COLORS
        assertEquals(colors.size, colors.map { it.first }.toSet().size)
        assertEquals(colors.size, colors.map { it.second }.toSet().size)
        colors.mapNotNull { it.first }.forEach { assertEquals(0xFF, it ushr 24) }
    }
}
