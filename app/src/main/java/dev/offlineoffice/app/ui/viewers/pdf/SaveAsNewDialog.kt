// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui.viewers.pdf

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.offlineoffice.app.R

/**
 * Shown by Save when the session advises a new file (e.g. a signed PDF): saving a copy is
 * the default and keeps the original untouched; overwriting stays available.
 */
@Composable
fun SaveAsNewDialog(
    displayName: String,
    suggestedName: String,
    onSaveAsNew: () -> Unit,
    onOverwrite: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_save_signed_title)) },
        text = {
            Column {
                Text(stringResource(R.string.pdf_save_signed_message, suggestedName, displayName))
            }
        },
        confirmButton = { TextButton(onClick = onSaveAsNew) { Text(stringResource(R.string.pdf_save_signed_as_new)) } },
        dismissButton = {
            Column {
                TextButton(onClick = onOverwrite) { Text(stringResource(R.string.pdf_save_signed_overwrite)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.pdf_cancel)) }
            }
        },
    )
}
