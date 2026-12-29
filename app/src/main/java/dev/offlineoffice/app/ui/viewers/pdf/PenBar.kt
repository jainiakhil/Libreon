// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import java.util.Locale

/**
 * What shows while drawing: the [hint], the pens and Done. Tap a pen to draw with it; tap it
 * again, or Tune, to change its colour and thickness.
 */
@Composable
fun PenBar(hint: String, onDone: () -> Unit) {
    val pens by PenStore.pens.collectAsState()
    val selected by PenStore.selected.collectAsState()
    var editing by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(hint, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { editing = selected }) { Icon(Icons.Outlined.Tune, stringResource(R.string.pdf_pen_tune)) }
            TextButton(onClick = onDone) { Text(stringResource(R.string.pdf_done)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            pens.forEachIndexed { slot, pen ->
                val chosen = slot == selected
                val penDesc = stringResource(
                    R.string.pdf_pen_description,
                    slot + 1,
                    stringResource(PenStore.colorNameRes(pen.color)),
                    widthLabel(pen.width),
                )
                val penActionLabel = stringResource(if (chosen) R.string.pdf_pen_change else R.string.pdf_pen_use)
                Box(
                    Modifier
                        .size(38.dp)
                        .padding(2.dp)
                        .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                        .semantics {
                            this.selected = chosen
                            contentDescription = penDesc
                        }
                        .clickable(
                            role = Role.RadioButton,
                            onClickLabel = penActionLabel,
                        ) { if (chosen) editing = slot else PenStore.select(slot) },
                    contentAlignment = Alignment.Center,
                ) { PenDot(pen) }
            }
        }
    }
    editing?.let { slot -> PenDialog(slot, pens[slot], onDismiss = { editing = null }) }
}

/** A dot in the pen's colour, as wide as its line (within reason), on a light disc. */
@Composable
private fun PenDot(pen: Pen) {
    Canvas(Modifier.size(26.dp)) {
        drawCircle(Color.White)
        val fraction = (pen.width - PenStore.MIN_WIDTH) / (PenStore.MAX_WIDTH - PenStore.MIN_WIDTH)
        drawCircle(Color(pen.color), radius = size.minDimension / 2 * (0.25f + 0.75f * fraction))
    }
}

/** Round colour buttons to pick one from, with the names screen readers say; null is "none". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T : Int?> ColorSwatches(colors: List<T>, labelRes: (T) -> Int, selected: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        colors.forEach { argb ->
            val chosen = argb == selected
            val name = stringResource(labelRes(argb))
            Box(
                Modifier
                    .size(40.dp)
                    .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .semantics { this.selected = chosen; contentDescription = name }
                    .clickable(role = Role.RadioButton) { onPick(argb) },
                contentAlignment = Alignment.Center,
            ) {
                BackgroundDot(argb, Modifier.size(40.dp).padding(if (chosen) 3.dp else 1.dp))
                if (chosen) Icon(Icons.Outlined.Check, null, tint = if (argb == null || Color(argb).luminance() > 0.5f) Color.Black else Color.White)
            }
        }
    }
}

@Composable
private fun PenDialog(slot: Int, pen: Pen, onDismiss: () -> Unit) {
    var color by remember { mutableStateOf(pen.color) }
    var width by remember { mutableStateOf(pen.width) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_pen_title, slot + 1)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pdf_pen_color), style = MaterialTheme.typography.labelLarge)
                ColorSwatches(PenStore.COLORS.map { it.first }, PenStore::colorNameRes, color, onPick = { color = it })
                Text(stringResource(R.string.pdf_pen_thickness_value, widthLabel(width)), style = MaterialTheme.typography.labelLarge)
                val thicknessDesc = stringResource(R.string.pdf_pen_thickness)
                Slider(
                    value = width,
                    onValueChange = { width = (it * 2).let(Math::round) / 2f },
                    valueRange = PenStore.MIN_WIDTH..PenStore.MAX_WIDTH,
                    modifier = Modifier.semantics { contentDescription = thicknessDesc },
                )
                // How the line will look on a page at its true size.
                Canvas(Modifier.fillMaxWidth().height(32.dp).background(Color.White, MaterialTheme.shapes.small)) {
                    val stroke = width * density * 160f / 72f
                    drawLine(Color(color), Offset(24f, size.height / 2), Offset(size.width - 24f, size.height / 2), stroke, StrokeCap.Round)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { PenStore.update(slot, Pen(color, width)); PenStore.select(slot); onDismiss() }) { Text(stringResource(R.string.pdf_done)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) } },
    )
}

@Composable
private fun widthLabel(width: Float): String {
    val value = if (width % 1f == 0f) width.toInt().toString() else String.format(Locale.ROOT, "%.1f", width)
    return stringResource(R.string.pdf_pen_width_pt, value)
}
