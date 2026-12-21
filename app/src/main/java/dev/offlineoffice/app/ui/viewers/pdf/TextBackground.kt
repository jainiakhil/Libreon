// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp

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

    fun nameOf(argb: Int?): String = COLORS.firstOrNull { it.first == argb }?.second ?: "custom colour"

    /** Black text, or white where the background is too dark for it. */
    fun inkOn(background: Int?): Int =
        if (background == null || contrastWithBlack(background) >= contrastWithWhite(background)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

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

/** Picks the colour behind an added text, with a preview of the text on it. */
@Composable
fun BackgroundDialog(current: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    var color by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Text background") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ColorSwatches(TextBackground.COLORS, color, onPick = { color = it })
                Box(
                    Modifier.fillMaxWidth().background(Color(color ?: 0xFFFFFFFF.toInt()), MaterialTheme.shapes.small).padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Sample text", color = Color(TextBackground.inkOn(color)))
                }
                Text(
                    "Drag the corner of the text to cover more. What's underneath is hidden, not removed from the file.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
