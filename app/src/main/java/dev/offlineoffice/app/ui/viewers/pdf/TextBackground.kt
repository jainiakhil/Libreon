// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** The colours that can go behind text added to a PDF (issue #11). */
object TextBackground {
    /** Paper-like colours first, then the pens' colours; null is no background. */
    val COLORS: List<Pair<Int?, String>> = listOf(
        null to "none",
        0xFFFFFFFF.toInt() to "white",
        0xFFFFF8E1.toInt() to "cream",
        0xFFEEEEEE.toInt() to "light grey",
        0xFFFFF59D.toInt() to "light yellow",
        0xFFC8E6C9.toInt() to "light green",
        0xFFBBDEFB.toInt() to "light blue",
        0xFFF8BBD0.toInt() to "light pink",
    ) + PenStore.COLORS

    @StringRes
    fun nameResOf(argb: Int?): Int = when (argb) {
        null -> R.string.pdf_color_none
        0xFFFFFFFF.toInt() -> R.string.pdf_color_white
        0xFFFFF8E1.toInt() -> R.string.pdf_color_cream
        0xFFEEEEEE.toInt() -> R.string.pdf_color_light_grey
        0xFFFFF59D.toInt() -> R.string.pdf_color_light_yellow
        0xFFC8E6C9.toInt() -> R.string.pdf_color_light_green
        0xFFBBDEFB.toInt() -> R.string.pdf_color_light_blue
        0xFFF8BBD0.toInt() -> R.string.pdf_color_light_pink
        else -> if (PenStore.COLORS.any { it.first == argb }) PenStore.colorNameRes(argb) else R.string.pdf_color_picked
    }

    /** Black text, or white where the background is too dark for it. */
    fun inkOn(background: Int?): Int =
        if (background == null || contrastWithBlack(background) >= contrastWithWhite(background)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

    /**
     * The colour most of [pixels] have, always opaque. Flat areas give their exact colour. For
     * scans, where paper is never one colour, it is the average of the most common shades.
     */
    fun dominantColor(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        val exact = pixels.asIterable().groupingBy { it }.eachCount().maxBy { it.value }
        if (exact.value >= pixels.size * 0.4f) return exact.key or OPAQUE
        val shade = pixels.asIterable().groupingBy { it and 0xF0F0F0 }.eachCount().maxBy { it.value }.key
        var centre = average(pixels.filter { it and 0xF0F0F0 == shade })
        // Once more around that average, so shades just across a step of 16 count too.
        centre = average(pixels.filter { near(it, centre) }.ifEmpty { listOf(centre) })
        return centre
    }

    private fun near(a: Int, b: Int) = listOf(16, 8, 0).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= 16 }

    private fun average(pixels: List<Int>): Int = listOf(16, 8, 0).fold(OPAQUE) { argb, shift ->
        argb or (pixels.sumOf { (it shr shift and 0xFF).toLong() }.toFloat() / pixels.size).roundToInt().shl(shift)
    }

    private const val OPAQUE = 0xFF000000.toInt()

    private fun contrastWithBlack(argb: Int) = (Color(argb).luminance() + 0.05f) / 0.05f
    private fun contrastWithWhite(argb: Int) = 1.05f / (Color(argb).luminance() + 0.05f)
}

/** A dot in the colour [argb]; for none, a white one struck through. */
@Composable
fun BackgroundDot(argb: Int?, modifier: Modifier) {
    val outline = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        drawCircle(if (argb == null) Color.White else Color(argb))
        drawCircle(outline, style = Stroke(1.dp.toPx()))
        if (argb == null) {
            val d = size.minDimension * 0.146f
            drawLine(Color(0xFFE53935), Offset(d, size.height - d), Offset(size.width - d, d), 2.dp.toPx())
        }
    }
}

/**
 * Picks the colour behind an added text, with a preview of the text on it. [onEyedropper]
 * goes off to pick the colour from the page.
 */
@Composable
fun BackgroundDialog(current: Int?, onPick: (Int?) -> Unit, onEyedropper: () -> Unit, onDismiss: () -> Unit) {
    var color by remember { mutableStateOf(current) }
    val colors = remember {
        val base = TextBackground.COLORS.map { it.first }
        if (current in base) base else base + current
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_text_background_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ColorSwatches(colors, TextBackground::nameResOf, color, onPick = { color = it })
                AssistChip(
                    onClick = onEyedropper,
                    label = { Text(stringResource(R.string.pdf_text_background_pick)) },
                    leadingIcon = { Icon(Icons.Outlined.Colorize, null, Modifier.size(18.dp)) },
                )
                Box(
                    Modifier.fillMaxWidth().background(Color(color ?: 0xFFFFFFFF.toInt()), MaterialTheme.shapes.small).padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.pdf_text_background_sample), color = Color(TextBackground.inkOn(color)))
                }
                Text(
                    stringResource(R.string.pdf_text_background_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text(stringResource(R.string.pdf_done)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) } },
    )
}
