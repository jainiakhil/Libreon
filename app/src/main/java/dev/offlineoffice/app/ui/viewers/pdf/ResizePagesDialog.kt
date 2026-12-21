// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Asks for the paper size and orientation that [count] pages should get ([all] of them or a selection). */
@Composable
fun ResizePagesDialog(count: Int, all: Boolean, onResize: (PaperSize, PaperOrientation) -> Unit, onDismiss: () -> Unit) {
    var paper by rememberSaveable { mutableStateOf(PaperSize.A4) }
    var orientation by rememberSaveable { mutableStateOf(PaperOrientation.KEEP) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    count == 1 -> "Resize page"
                    all -> "Resize all $count pages"
                    else -> "Resize $count pages"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("The content is scaled to fit the new size, keeps its proportions and is centred.")
                Heading("Paper size")
                Column(Modifier.selectableGroup()) {
                    PaperSize.entries.forEach { Choice(it.label, it.detail, it == paper) { paper = it } }
                }
                Heading("Orientation")
                Column(Modifier.selectableGroup()) {
                    PaperOrientation.entries.forEach { Choice(it.label, null, it == orientation) { orientation = it } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onResize(paper, orientation) }) { Text("Resize") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun Choice(label: String, detail: String?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp).weight(1f))
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
