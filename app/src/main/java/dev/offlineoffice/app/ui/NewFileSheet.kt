// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import dev.offlineoffice.app.doc.DocumentKind
import dev.offlineoffice.app.doc.NewFile
import dev.offlineoffice.app.doc.NewFileType

/**
 * "New file": the types Libreon can edit, grouped by category, plus an empty file the user
 * names. Picking one asks where to save it (the system's file picker), then opens it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewFileSheet(onCreate: (NewFile) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var naming by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.padding(bottom = 16.dp)) {
            item {
                Text(
                    stringResource(R.string.ui_new_file_title),
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            NewFileType.Category.entries.forEach { category ->
                item(key = category.name) {
                    Text(
                        stringResource(category.title),
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(NewFileType.entries.filter { it.category == category }, key = { it.name }) { type ->
                    val kind = DocumentKind.detect(type.fileName(context), type.mimeType)
                    ListItem(
                        modifier = Modifier.clickable(role = Role.Button) { onCreate(NewFile.of(context, type)) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        leadingContent = { Icon(kind?.icon ?: Icons.AutoMirrored.Outlined.InsertDriveFile, null) },
                        headlineContent = { Text(stringResource(type.label)) },
                        supportingContent = { Text(".${type.extension}") },
                    )
                }
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button) { naming = true },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    leadingContent = { Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null) },
                    headlineContent = { Text(stringResource(R.string.ui_new_empty_file_item)) },
                    supportingContent = { Text(stringResource(R.string.ui_new_empty_file_subtitle)) },
                )
            }
        }
    }
    if (naming) {
        EmptyFileDialog(onCreate = { naming = false; onCreate(it) }, onDismiss = { naming = false })
    }
}

@Composable
private fun EmptyFileDialog(onCreate: (NewFile) -> Unit, onDismiss: () -> Unit) {
    // The name is selected up to the extension, ready to type over.
    val defaultName = stringResource(R.string.ui_new_empty_default_name)
    var name by remember { mutableStateOf(TextFieldValue(defaultName, TextRange(0, defaultName.substringBeforeLast('.').length))) }
    val trimmed = name.text.trim()
    val ext = trimmed.substringAfterLast('.', "")
    val valid = trimmed.isNotEmpty() && ext.isNotEmpty() && trimmed.substringBeforeLast('.').isNotBlank() && '/' !in trimmed
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_new_empty_file_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.focusRequester(focus),
                    label = { Text(stringResource(R.string.ui_new_file_name_label)) },
                    singleLine = true,
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = {
                        Text(
                            stringResource(
                                when {
                                    trimmed.isNotEmpty() && !valid -> R.string.ui_new_file_name_error
                                    DocumentKind.detect(trimmed, NewFileType.mimeTypeFor(trimmed)) == null -> R.string.ui_new_file_name_plain_text_hint
                                    else -> R.string.ui_new_file_name_extension_hint
                                },
                            ),
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onCreate(NewFile.named(trimmed)) }),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(NewFile.named(trimmed)) }, enabled = valid) { Text(stringResource(R.string.ui_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}
