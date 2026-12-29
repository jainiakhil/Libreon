// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Text
import dev.offlineoffice.app.R
import dev.offlineoffice.office.OfficeFonts
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Fonts (issue #31): add .ttf, .otf or .ttc files for Office documents, for example
 * for a language or an older regional font Android doesn't ship, and remove them again.
 */
@Composable
fun FontSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fonts by remember { mutableStateOf<List<OfficeFonts.Font>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    // Shown in a dialog: a toast is cut off after two lines.
    var report by remember { mutableStateOf<String?>(null) }
    suspend fun reload() {
        fonts = withContext(Dispatchers.IO) { OfficeFonts.list(context) }
    }
    LaunchedEffect(Unit) { reload() }

    // Any type: file managers often label fonts as plain binary files. Each file is checked.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val added = mutableListOf<String>()
            val problems = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        added += OfficeFonts.add(context, uri)
                    } catch (e: IOException) {
                        problems += e.message ?: context.getString(R.string.ui_font_add_error)
                    } catch (e: SecurityException) {
                        problems += context.getString(R.string.ui_font_read_error)
                    }
                }
            }
            reload()
            busy = false
            val done = when (added.size) {
                0 -> null
                1 -> context.getString(R.string.ui_font_added_one, added[0])
                else -> context.getString(R.string.ui_fonts_added, added.size)
            }
            if (problems.isEmpty()) {
                Toast.makeText(context, done, Toast.LENGTH_LONG).show()
            } else {
                report = (listOfNotNull(done) + problems).joinToString("\n\n")
            }
        }
    }

    report?.let { text ->
        AlertDialog(
            onDismissRequest = { report = null },
            confirmButton = { TextButton(onClick = { report = null }) { Text(stringResource(R.string.ui_ok)) } },
            title = { Text(stringResource(R.string.ui_fonts_adding_title)) },
            text = { Text(text) },
        )
    }

    Column {
        ListItem(
            modifier = Modifier.selectable(selected = false, enabled = !busy, role = Role.Button) { pick.launch(arrayOf("*/*")) },
            headlineContent = { Text(stringResource(if (busy) R.string.ui_fonts_adding else R.string.ui_fonts_add)) },
            supportingContent = {
                Text(stringResource(R.string.ui_fonts_add_description))
            },
            leadingContent = { Icon(Icons.Outlined.FontDownload, null) },
        )
        fonts.forEach { font ->
            ListItem(
                headlineContent = { Text(font.name) },
                supportingContent = { Text(font.file.name) },
                leadingContent = { Icon(Icons.Outlined.TextFields, null) },
                trailingContent = {
                    IconButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { OfficeFonts.remove(font) }
                            reload()
                            Toast.makeText(context, context.getString(R.string.ui_font_removed, font.name), Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.Outlined.Delete, stringResource(R.string.ui_font_remove, font.name)) }
                },
            )
        }
    }
}
