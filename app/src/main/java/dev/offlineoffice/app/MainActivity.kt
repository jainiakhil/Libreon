// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import dev.offlineoffice.app.data.Settings
import dev.offlineoffice.app.doc.DocumentKind
import dev.offlineoffice.app.doc.NewFile
import dev.offlineoffice.app.tabs.OpenOrigin
import dev.offlineoffice.app.tabs.SaveResult
import dev.offlineoffice.app.ui.AppRoot
import dev.offlineoffice.app.ui.AppTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The system's "save as" picker for one file: input is (MIME type, suggested name). */
private class CreateTypedDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>) =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.first)
            .putExtra(Intent.EXTRA_TITLE, input.second)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.takeIf { resultCode == android.app.Activity.RESULT_OK }?.data
}

/**
 * The type to give the "save as" picker for [name]. Android works out the file's extension from
 * this type: with "any type" it treated a clash as "file.odt (1)", which nothing could open.
 * The type Android itself maps the extension to keeps it intact ("file (1).odt"); for an
 * extension it does not know, octet-stream keeps the name as typed.
 */
internal fun mimeForSaving(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext.takeIf { it.isNotEmpty() }?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) } ?: "application/octet-stream"
}

class MainActivity : ComponentActivity() {

    private val app get() = application as OfficeApp

    private val openDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { open(it, OpenOrigin.PICKER, null) }
    }

    /** The tab being saved with "Save as", and the name suggested for it. */
    private var pendingSaveAs: Pair<String, String>? = null
    private val createDocument = registerForActivityResult(CreateTypedDocument()) { uri ->
        val (tabId, suggested) = pendingSaveAs ?: return@registerForActivityResult
        pendingSaveAs = null
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = app.tabs.saveAs(tabId, uri)
            val saved = app.tabs.tabs.value.firstOrNull { it.id == tabId }?.displayName
            if (result == SaveResult.Saved && saved != null && saved != suggested) {
                // The picker does not replace a file whose name is typed in: Android picks a free
                // name instead. Say so, and how to replace a file.
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.ui_save_as_renamed, saved, suggested),
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                reportSave(result)
            }
        }
    }

    /** A new file waiting for the user to pick where it goes (see [createNewFile]). */
    private var pendingNewFile: NewFile? = null
    private val createNewFile = registerForActivityResult(CreateTypedDocument()) { uri ->
        val file = pendingNewFile ?: return@registerForActivityResult
        pendingNewFile = null
        if (uri != null) lifecycleScope.launch { writeAndOpen(uri, file) }
    }

    /** A PDF exported to the cache, waiting for the user to pick where it goes. */
    private var pendingExport: File? = null
    private val createPdf = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val file = pendingExport ?: return@registerForActivityResult
        pendingExport = null
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                }
            }
            Toast.makeText(
                this@MainActivity,
                if (result.isSuccess) R.string.ui_pdf_saved else R.string.ui_pdf_save_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The activity may be recreated (e.g. a window resize) while the save picker is open.
        pendingSaveAs = savedInstanceState?.getStringArray(KEY_PENDING_SAVE_AS)?.let { it[0] to it[1] }
        pendingNewFile = savedInstanceState?.getStringArray(KEY_PENDING_NEW_FILE)?.let { NewFile(it[0], it[1], it[2].ifEmpty { null }) }
        setContent {
            val mode by app.settings.theme.collectAsState()
            val lightTabs by app.settings.lightTabs.collectAsState()
            val dark = when (mode) {
                Settings.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                Settings.ThemeMode.LIGHT -> false
                Settings.ThemeMode.DARK -> true
            }
            // System bar icons follow the app theme, which may differ from the system's.
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            app.tabs.darkPagesFor = { id -> dark && id !in lightTabs }
            AppTheme(dark) {
                AppRoot(
                    tabs = app.tabs,
                    settings = app.settings,
                    onOpen = { openDocuments.launch(DocumentKind.pickerMimeTypes) },
                    onNewFile = ::launchNewFile,
                    onSaveAs = ::launchSaveAs,
                    onShare = ::share,
                    onExportPdf = ::exportPdf,
                    onMessage = { Toast.makeText(this, it, Toast.LENGTH_LONG).show() },
                )
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingSaveAs?.let { outState.putStringArray(KEY_PENDING_SAVE_AS, arrayOf(it.first, it.second)) }
        pendingNewFile?.let { outState.putStringArray(KEY_PENDING_NEW_FILE, arrayOf(it.name, it.mimeType, it.templateAsset.orEmpty())) }
    }

    override fun onStop() {
        super.onStop()
        app.tabs.persistAll()
    }

    private fun launchNewFile(file: NewFile) {
        pendingNewFile = file
        createNewFile.launch(file.mimeType to file.name)
    }

    /** Writes the blank content of [file] (nothing for an empty file) to [uri], then opens it. */
    private suspend fun writeAndOpen(uri: Uri, file: NewFile) {
        val written = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openOutputStream(uri, "wt")!!.use { out ->
                    file.templateAsset?.let { asset -> assets.open(asset).use { it.copyTo(out) } }
                }
            }
        }
        if (written.isFailure) {
            Toast.makeText(this, getString(R.string.ui_create_file_failed, file.name), Toast.LENGTH_LONG).show()
            return
        }
        open(uri, OpenOrigin.PICKER, file.mimeType)
    }

    private fun launchSaveAs(tabId: String, suggestedName: String) {
        pendingSaveAs = tabId to suggestedName
        createDocument.launch(mimeForSaving(suggestedName) to suggestedName)
    }

    /**
     * Sends the document, with any unsaved edits (as a PDF with [asPdf]), to another app.
     * The copy lives in the cache until the next share; the original is not changed.
     */
    private fun share(tabId: String, displayName: String, asPdf: Boolean) {
        lifecycleScope.launch {
            val name = if (asPdf) displayName.substringBeforeLast('.') + ".pdf" else displayName
            val dir = File(cacheDir, "share").apply { deleteRecursively(); mkdirs() }
            val file = File(dir, name)
            runCatching { app.tabs.exportCopy(tabId, file, asPdf) }.onFailure {
                Toast.makeText(this@MainActivity, getString(R.string.ui_share_failed, it.message), Toast.LENGTH_LONG).show()
                return@launch
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
            val type = if (asPdf) "application/pdf" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
            val send = Intent(Intent.ACTION_SEND).apply {
                setType(type)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, null))
        }
    }

    /** Exports an Office document as a PDF, then asks where to save it. */
    private fun exportPdf(tabId: String, displayName: String) {
        lifecycleScope.launch {
            val dir = File(cacheDir, "export").apply { deleteRecursively(); mkdirs() }
            val file = File(dir, "export.pdf")
            runCatching { app.tabs.exportCopy(tabId, file, asPdf = true) }.onFailure {
                Toast.makeText(this@MainActivity, getString(R.string.ui_export_failed, it.message), Toast.LENGTH_LONG).show()
                return@launch
            }
            pendingExport = file
            createPdf.launch(displayName.substringBeforeLast('.') + ".pdf")
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        uris.filter { it.scheme == "content" }.forEach { open(it, OpenOrigin.INTENT, intent.type) }
    }

    private fun open(uri: Uri, origin: OpenOrigin, mimeHint: String?) {
        lifecycleScope.launch {
            app.ready.await()
            runCatching { app.tabs.open(uri, origin, mimeHint) }
                .onFailure { Toast.makeText(this@MainActivity, it.message ?: getString(R.string.ui_cannot_open_file), Toast.LENGTH_LONG).show() }
        }
    }

    private fun reportSave(result: SaveResult) {
        val text = when (result) {
            SaveResult.Saved -> getString(R.string.ui_saved)
            is SaveResult.Failed -> getString(R.string.ui_save_failed, result.message)
            else -> return
        }
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val KEY_PENDING_SAVE_AS = "pendingSaveAs"
        const val KEY_PENDING_NEW_FILE = "pendingNewFile"
    }
}
