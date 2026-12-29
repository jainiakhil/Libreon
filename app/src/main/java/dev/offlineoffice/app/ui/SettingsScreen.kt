// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.offlineoffice.app.R
import dev.offlineoffice.app.data.Settings

/** Full-screen settings: theme, the tab bar, and about. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, onLicenses: () -> Unit, onDismiss: () -> Unit) {
    val theme by settings.theme.collectAsState()
    val tabBar by settings.tabBar.collectAsState()
    val hideBars by settings.hideBars.collectAsState()
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Drawn edge to edge: give the status and navigation bar icons the theme's contrast.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val dark = LocalDarkTheme.current
        SideEffect {
            window?.let { WindowCompat.getInsetsController(it, it.decorView) }?.apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.ui_settings)) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                SectionTitle(stringResource(R.string.ui_settings_appearance))
                Column(Modifier.selectableGroup()) {
                    Settings.ThemeMode.entries.forEach { mode ->
                        ListItem(
                            modifier = Modifier.selectable(selected = theme == mode, role = Role.RadioButton) { settings.setTheme(mode) },
                            headlineContent = { Text(stringResource(mode.label)) },
                            supportingContent = if (mode == Settings.ThemeMode.SYSTEM) ({ Text(stringResource(R.string.ui_theme_system_description)) }) else null,
                            leadingContent = { RadioButton(selected = theme == mode, onClick = null) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.ui_settings_theme_office_note),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle(stringResource(R.string.ui_settings_tabs))
                ListItem(
                    modifier = Modifier.toggleable(value = tabBar, role = Role.Switch) { settings.setTabBar(it) },
                    headlineContent = { Text(stringResource(R.string.ui_settings_tab_bar)) },
                    supportingContent = { Text(stringResource(R.string.ui_settings_tab_bar_description)) },
                    trailingContent = { Switch(checked = tabBar, onCheckedChange = null) },
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle(stringResource(R.string.ui_settings_reading))
                ListItem(
                    modifier = Modifier.toggleable(value = hideBars, role = Role.Switch) { settings.setHideBars(it) },
                    headlineContent = { Text(stringResource(R.string.ui_settings_hide_bars)) },
                    supportingContent = { Text(stringResource(R.string.ui_settings_hide_bars_description)) },
                    trailingContent = { Switch(checked = hideBars, onCheckedChange = null) },
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle(stringResource(R.string.ui_settings_fonts))
                FontSettings()
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle(stringResource(R.string.ui_settings_tips))
                ListItem(
                    modifier = Modifier.selectable(selected = false, role = Role.Button) {
                        settings.resetTips()
                        Toast.makeText(context, R.string.ui_settings_tips_reset_toast, Toast.LENGTH_SHORT).show()
                    },
                    headlineContent = { Text(stringResource(R.string.ui_settings_show_tips_again)) },
                    supportingContent = { Text(stringResource(R.string.ui_settings_show_tips_again_description)) },
                    leadingContent = { Icon(Icons.Outlined.Lightbulb, null) },
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionTitle(stringResource(R.string.ui_settings_about))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.ui_settings_version, stringResource(R.string.app_name), version)) },
                    supportingContent = { Text(stringResource(R.string.ui_settings_about_description, stringResource(R.string.app_tagline))) },
                )
                ListItem(
                    modifier = Modifier.selectable(selected = false, role = Role.Button, onClick = onLicenses),
                    headlineContent = { Text(stringResource(R.string.ui_open_source_licenses)) },
                )
                ListItem(
                    modifier = Modifier.selectable(selected = false, role = Role.Button) { openInBrowser(context, ISSUES_URL) },
                    headlineContent = { Text(stringResource(R.string.ui_settings_report_problem)) },
                    supportingContent = { Text(stringResource(R.string.ui_settings_report_problem_description)) },
                    leadingContent = { Icon(Icons.Outlined.BugReport, null) },
                )
                CoffeeBanner(onClick = { openInBrowser(context, COFFEE_URL) })
                var fox by remember { mutableStateOf(false) }
                Image(
                    painterResource(R.drawable.libreon_logo),
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 32.dp).size(120.dp)
                        .foxTaps { fox = true },
                )
                if (fox) FlyingFox(onDone = { fox = false })
            }
        }
    }
}

private const val ISSUES_URL = "https://github.com/jainiakhil/Libreon/issues"
private const val COFFEE_URL = "https://buymeacoffee.com/jainiakhil"

/**
 * Hands a web link to the browser. Libreon has no internet permission and never loads
 * anything itself; these links only open when the user taps them.
 */
private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.ui_no_browser_for_url, url), Toast.LENGTH_LONG).show()
    }
}

/** The one place the app asks for support: a tip jar at the very end of Settings. */
@Composable
private fun CoffeeBanner(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.large,
        color = Color(0xFFFFDD00),
        contentColor = Color(0xFF1E1E1E),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LocalCafe, null, Modifier.size(36.dp))
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.ui_settings_coffee_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.ui_settings_coffee_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.ui_opens_in_browser), Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}
