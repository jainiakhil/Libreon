// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import dev.offlineoffice.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A pen for drawings and shapes: its colour and line thickness in points. */
data class Pen(val color: Int, val width: Float)

/**
 * The pens offered while drawing (issue #25): [SLOTS] slots, each with its own colour and
 * thickness, shared by every document and kept between sessions.
 */
object PenStore {
    const val SLOTS = 10
    const val MIN_WIDTH = 0.5f
    const val MAX_WIDTH = 12f

    /** Colours a pen can take, with names for screen readers. */
    val COLORS = listOf(
        0xFFE53935.toInt() to "red",
        0xFFFB8C00.toInt() to "orange",
        0xFFFDD835.toInt() to "yellow",
        0xFF43A047.toInt() to "green",
        0xFF00897B.toInt() to "teal",
        0xFF1E88E5.toInt() to "blue",
        0xFF3949AB.toInt() to "indigo",
        0xFF8E24AA.toInt() to "purple",
        0xFFD81B60.toInt() to "pink",
        0xFF6D4C41.toInt() to "brown",
        0xFF757575.toInt() to "grey",
        0xFF000000.toInt() to "black",
    )

    private val DEFAULTS = listOf(
        Pen(0xFFE53935.toInt(), 2f),
        Pen(0xFF1E88E5.toInt(), 2f),
        Pen(0xFF43A047.toInt(), 2f),
        Pen(0xFF000000.toInt(), 2f),
        Pen(0xFF000000.toInt(), 1f),
        Pen(0xFFE53935.toInt(), 5f),
        Pen(0xFF1E88E5.toInt(), 5f),
        Pen(0xFFFDD835.toInt(), 10f),
        Pen(0xFFFB8C00.toInt(), 3f),
        Pen(0xFF8E24AA.toInt(), 3f),
    )

    private var prefs: SharedPreferences? = null
    private val _pens = MutableStateFlow(DEFAULTS)
    val pens: StateFlow<List<Pen>> = _pens.asStateFlow()
    private val _selected = MutableStateFlow(0)
    val selected: StateFlow<Int> = _selected.asStateFlow()

    @StringRes
    fun colorNameRes(argb: Int): Int = when (argb) {
        0xFFE53935.toInt() -> R.string.pdf_color_red
        0xFFFB8C00.toInt() -> R.string.pdf_color_orange
        0xFFFDD835.toInt() -> R.string.pdf_color_yellow
        0xFF43A047.toInt() -> R.string.pdf_color_green
        0xFF00897B.toInt() -> R.string.pdf_color_teal
        0xFF1E88E5.toInt() -> R.string.pdf_color_blue
        0xFF3949AB.toInt() -> R.string.pdf_color_indigo
        0xFF8E24AA.toInt() -> R.string.pdf_color_purple
        0xFFD81B60.toInt() -> R.string.pdf_color_pink
        0xFF6D4C41.toInt() -> R.string.pdf_color_brown
        0xFF757575.toInt() -> R.string.pdf_color_grey
        0xFF000000.toInt() -> R.string.pdf_color_black
        else -> R.string.pdf_color_custom
    }

    /** Reads the saved pens, once per process. */
    fun load(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("pens", Context.MODE_PRIVATE)
        prefs = p
        val saved = p.getString(KEY_PENS, null)?.split(';')?.mapNotNull { entry ->
            val (color, width) = entry.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val c = color.toLongOrNull(16)?.toInt() ?: return@mapNotNull null
            val w = width.toFloatOrNull()?.coerceIn(MIN_WIDTH, MAX_WIDTH) ?: return@mapNotNull null
            Pen(c, w)
        }
        if (saved != null && saved.size == SLOTS) _pens.value = saved
        _selected.value = p.getInt(KEY_SELECTED, 0).coerceIn(0, SLOTS - 1)
    }

    fun select(slot: Int) {
        _selected.value = slot.coerceIn(0, SLOTS - 1)
        prefs?.edit()?.putInt(KEY_SELECTED, _selected.value)?.apply()
    }

    fun update(slot: Int, pen: Pen) {
        _pens.value = _pens.value.toMutableList().also { it[slot] = pen.copy(width = pen.width.coerceIn(MIN_WIDTH, MAX_WIDTH)) }
        prefs?.edit()?.putString(
            KEY_PENS,
            _pens.value.joinToString(";") { "${Integer.toHexString(it.color)}:${it.width}" },
        )?.apply()
    }

    private const val KEY_PENS = "pens"
    private const val KEY_SELECTED = "selected"
}
