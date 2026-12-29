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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R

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
                    count == 1 -> stringResource(R.string.pdf_resize_title_single)
                    all -> pluralStringResource(R.plurals.pdf_resize_title_all, count, count)
                    else -> pluralStringResource(R.plurals.pdf_resize_title_selected, count, count)
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.pdf_resize_description))
                Heading(stringResource(R.string.pdf_resize_paper_size))
                Column(Modifier.selectableGroup()) {
                    PaperSize.entries.forEach { Choice(stringResource(it.label), stringResource(it.detail), it == paper) { paper = it } }
                }
                Heading(stringResource(R.string.pdf_resize_orientation))
                Column(Modifier.selectableGroup()) {
                    PaperOrientation.entries.forEach { Choice(stringResource(it.label), null, it == orientation) { orientation = it } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onResize(paper, orientation) }) { Text(stringResource(R.string.pdf_resize)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) } },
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
