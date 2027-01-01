// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import android.app.Activity
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.offlineoffice.app.R
import dev.offlineoffice.app.data.Settings
import dev.offlineoffice.app.data.TabEntity
import dev.offlineoffice.app.doc.DocumentKind
import dev.offlineoffice.app.doc.NewFile
import dev.offlineoffice.app.extract.ExtractDialog
import dev.offlineoffice.app.session.DocumentSession
import dev.offlineoffice.app.session.DocumentTools
import dev.offlineoffice.app.session.OfficeSession
import dev.offlineoffice.app.session.PdfSession
import dev.offlineoffice.app.session.SaveAdvice
import dev.offlineoffice.app.tabs.SaveResult
import dev.offlineoffice.app.tabs.SessionState
import dev.offlineoffice.app.tabs.TabManager
import dev.offlineoffice.app.ui.viewers.DocumentHost
import dev.offlineoffice.app.ui.viewers.pdf.PageImagesDialog
import dev.offlineoffice.app.ui.viewers.pdf.SaveAsNewDialog
import dev.offlineoffice.office.OfficeClient
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppRoot(
    tabs: TabManager,
    settings: Settings,
    onOpen: () -> Unit,
    onNewFile: (NewFile) -> Unit,
    onSaveAs: (tabId: String, suggestedName: String) -> Unit,
    onShare: (tabId: String, displayName: String, asPdf: Boolean) -> Unit,
    onExportPdf: (tabId: String, displayName: String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val tabList by tabs.tabs.collectAsState()
    val activeId by tabs.activeId.collectAsState()
    val sessions by tabs.sessions.collectAsState()
    val restored by tabs.restored.collectAsState()
    val lightTabs by settings.lightTabs.collectAsState()
    val tabBar by settings.tabBar.collectAsState()
    val dark = LocalDarkTheme.current
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val short = shortWindow
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showHome by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var extractFrom by remember { mutableStateOf<Pair<TabEntity, DocumentSession>?>(null) }
    var pageImagesFor by remember { mutableStateOf<PdfSession?>(null) }
    var showLicenses by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var confirmCloseAll by remember { mutableStateOf(false) }
    var confirmClearHome by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf<TabEntity?>(null) }
    var confirmClose by remember { mutableStateOf<TabEntity?>(null) }
    var conflictTab by remember { mutableStateOf<TabEntity?>(null) }
    var noAccessTab by remember { mutableStateOf<TabEntity?>(null) }
    var otherFile by remember { mutableStateOf<Pair<TabEntity, SaveResult.OtherFile>?>(null) }
    var saveAsNewTab by remember { mutableStateOf<TabEntity?>(null) }
    var wordCount by remember { mutableStateOf<WordCountRequest?>(null) }

    // A document opened (or switched to) while Home is showing comes to the front.
    LaunchedEffect(activeId) { showHome = false }
    LaunchedEffect(tabs) { tabs.activations.collect { showHome = false } }
    val active = tabList.firstOrNull { it.id == activeId }?.takeUnless { showHome }
    LaunchedEffect(tabList) { settings.retainLightTabs(tabList.map { it.id }.toSet()) }

    // Back from a document returns to Home; back on Home leaves the app as usual.
    BackHandler(enabled = active != null) { showHome = true }

    // Full-screen reading: the bars go, and back (or the button in the corner) brings them back.
    var fullScreen by remember { mutableStateOf(false) }
    if (active == null) fullScreen = false
    BackHandler(enabled = fullScreen) { fullScreen = false }
    FullScreenEffect(fullScreen)

    // Reading on in a PDF or an Office document hides the bars; scrolling up brings them back. Screen readers scroll
    // by themselves and need the bars to stay where they are.
    val hideBars by settings.hideBars.collectAsState()
    val touchExploration = remember { context.getSystemService(AccessibilityManager::class.java) }.isTouchExplorationEnabled
    val barDistance = with(LocalDensity.current) { 48.dp.toPx() }
    val office = active?.kind?.engine == DocumentKind.Engine.OFFICE
    val bars = remember(active?.id, barDistance) {
        if (office) HidingBars(barDistance, HidingBars.OFFICE_SETTLE_MS) else HidingBars(barDistance)
    }
    val barsCanHide = hideBars && !touchExploration && (office || active?.kind == DocumentKind.PDF)
    val barsHidden = barsCanHide && bars.hidden
    val barsShown = remember { MutableTransitionState(true) }
    barsShown.targetState = !fullScreen && !barsHidden
    // An Office page scrolls in its own process and reports it from there.
    val officePage = active?.let { (sessions[it.id] as? SessionState.Ready)?.session as? OfficeSession }?.document
    val typing by rememberUpdatedState(WindowInsets.isImeVisible)
    val density = LocalDensity.current
    LaunchedEffect(officePage, bars) {
        officePage?.scrolls?.collect { dp ->
            // Keep the page's size while the keyboard is up.
            if (dp == OfficeClient.AT_TOP) bars.show() else if (dp > 0 || !typing) bars.scrolled(dp * density.density)
        }
    }
    LaunchedEffect(officePage, bars) { officePage?.state?.collect { if (it is OfficeClient.State.Failed) bars.show() } }

    fun select(id: String) {
        showHome = false
        tabs.activate(id)
    }

    fun handleSave(tab: TabEntity, result: SaveResult) = when (result) {
        SaveResult.Saved -> onMessage(context.getString(R.string.ui_saved_file, tab.displayName))
        SaveResult.NeedsSaveAs -> noAccessTab = tab
        SaveResult.Conflict -> conflictTab = tab
        is SaveResult.OtherFile -> otherFile = tab to result
        is SaveResult.Failed -> onMessage(context.getString(R.string.ui_save_failed, result.message))
    }

    // Picking the original again gives Libreon the write access another app did not (issue #42).
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    val pickOriginal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val tab = tabs.tabs.value.firstOrNull { it.id == replacing }
        replacing = null
        if (uri != null && tab != null) scope.launch { handleSave(tab, tabs.replaceOriginal(tab.id, uri)) }
    }

    fun saveAdvice(tab: TabEntity) = ((sessions[tab.id] as? SessionState.Ready)?.session as? SaveAdvice)
        ?.takeIf { it.prefersSaveAsNew }

    fun save(tab: TabEntity) {
        if (saveAdvice(tab) != null) saveAsNewTab = tab else scope.launch { handleSave(tab, tabs.save(tab.id)) }
    }

    fun tools(tab: TabEntity) = (sessions[tab.id] as? SessionState.Ready)?.session as? DocumentTools

    fun requestClose(tab: TabEntity) {
        if (tab.dirty) confirmClose = tab else tabs.close(tab.id)
    }

    Scaffold(
        topBar = {
            AnimatedVisibility(
                visibleState = barsShown,
                enter = expandVertically(expandFrom = Alignment.Bottom),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) { Column {
                TopAppBar(
                    expandedHeight = if (short) SLIM_APP_BAR else TopAppBarDefaults.TopAppBarExpandedHeight,
                    title = {
                        if (active == null) {
                            HomeTitle()
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    active.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (active.dirty) Badge(Modifier.padding(start = 6.dp))
                            }
                        }
                    },
                    navigationIcon = {
                        if (active != null) {
                            IconButton(onClick = { showHome = true }) { Icon(Icons.Outlined.Home, stringResource(R.string.ui_home)) }
                        }
                    },
                    actions = {
                        if (active != null) {
                            IconButton(onClick = { tools(active)?.findRequests?.tryEmit(Unit) }, enabled = tools(active) != null) {
                                Icon(Icons.Outlined.Search, stringResource(R.string.ui_find_in_document))
                            }
                            IconButton(onClick = { save(active) }, enabled = active.dirty) { Icon(Icons.Outlined.Save, stringResource(R.string.ui_save)) }
                        }
                        if (wide && tabList.isNotEmpty()) {
                            IconButton(onClick = { settings.setTabBar(!tabBar) }) {
                                Icon(
                                    if (tabBar) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    stringResource(if (tabBar) R.string.ui_hide_tab_bar else R.string.ui_show_tab_bar),
                                )
                            }
                        }
                        TabCountChip(count = tabList.size, onClick = { showSwitcher = true })
                        OverflowMenu(
                            hasActive = active != null,
                            onOpen = onOpen,
                            onNew = { showNewFile = true },
                            onSaveAs = { active?.let { onSaveAs(it.id, it.displayName) } },
                            onClose = { active?.let(::requestClose) },
                            onWordCount = { active?.let { tab -> tools(tab)?.let { wordCount = WordCountRequest(tab.displayName, it) } } },
                            onShare = { asPdf -> active?.let { onShare(it.id, it.displayName, asPdf) } },
                            onExportPdf = active?.takeIf { it.kind.engine == DocumentKind.Engine.OFFICE }
                                ?.let { tab -> { onExportPdf(tab.id, tab.displayName) } },
                            onPageImages = active?.let { tab -> (sessions[tab.id] as? SessionState.Ready)?.session as? PdfSession }
                                ?.let { pdf -> { pageImagesFor = pdf } },
                            onExtract = active?.let { tab -> (sessions[tab.id] as? SessionState.Ready)?.session?.let { tab to it } }
                                ?.takeIf { (tab, _) -> tab.kind.engine != DocumentKind.Engine.TEXT }
                                ?.let { from -> { extractFrom = from } },
                            extractLabel = if (active?.kind == DocumentKind.PDF) R.string.extract_menu_pictures else R.string.extract_menu,
                            onFullScreen = { fullScreen = true },
                            onDiscard = active?.takeIf { it.dirty }?.let { tab -> { confirmDiscard = tab } },
                            lightPages = active?.takeIf { dark }?.let { it.id in lightTabs },
                            onLightPages = { light -> active?.let { settings.setLightPages(it.id, light) } },
                            onCloseAll = if (tabList.isNotEmpty()) ({ confirmCloseAll = true }) else null,
                            onClearHome = if (active == null) ({ confirmClearHome = true }) else null,
                            onSettings = { showSettings = true },
                            onLicenses = { showLicenses = true },
                        )
                    },
                )
                BoxWithConstraints {
                    if (maxWidth >= 600.dp && tabList.isNotEmpty() && tabBar) {
                        val index = tabList.indexOfFirst { it.id == active?.id }
                        PrimaryScrollableTabRow(selectedTabIndex = index.coerceAtLeast(0), edgePadding = 8.dp) {
                            tabList.forEach { tab ->
                                val selected = tab.id == active?.id
                                val text = @Composable { Text(tab.displayName + if (tab.dirty) " •" else "", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                val icon = @Composable { Icon(tab.kind.icon, null, Modifier.size(18.dp)) }
                                if (short) {
                                    LeadingIconTab(selected, onClick = { select(tab.id) }, text = text, icon = icon, modifier = Modifier.height(SLIM_BAR))
                                } else {
                                    Tab(selected, onClick = { select(tab.id) }, text = text, icon = icon)
                                }
                            }
                        }
                    }
                }
            } }
        },
    ) { scaffoldPadding ->
        // While the bars slide away the page must not go under the status bar.
        val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val padding = PaddingValues(
            start = scaffoldPadding.calculateStartPadding(LocalLayoutDirection.current),
            top = maxOf(scaffoldPadding.calculateTopPadding(), statusBar),
            end = scaffoldPadding.calculateEndPadding(LocalLayoutDirection.current),
            bottom = scaffoldPadding.calculateBottomPadding(),
        )
        // The keyboard covers the navigation bar, which [padding] already leaves room for.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (active == null) {
                HomeScreen(tabs = tabs, onOpen = onOpen, onNew = { showNewFile = true }, onSelectTab = ::select, onMessage = onMessage)
            } else {
                // Each new size makes an Office page lay itself out again, so it gets its largest
                // size until the bars are fully back, and only slides with them.
                val behindBars = with(density) { (padding.calculateTopPadding() - statusBar).roundToPx() }
                val oneSize = office && !(barsShown.isIdle && barsShown.currentState)
                Column(Modifier.fillMaxSize().extraHeight(if (oneSize) behindBars else 0)) {
                    if (active.id in restored) {
                        RestoredBanner(
                            onKeep = { tabs.dismissRestored(active.id) },
                            onDiscard = { tabs.discardChanges(active.id) },
                        )
                    }
                    when (val state = sessions[active.id]) {
                        is SessionState.Ready -> {
                            // A tab can ask for light pages while the app is dark.
                            val light = dark && active.id in lightTabs
                            AppTheme(dark = dark && !light) {
                                Surface(color = MaterialTheme.colorScheme.background) {
                                    CompositionLocalProvider(LocalFullScreen provides fullScreen, LocalBarsHidden provides barsHidden) {
                                        Box(if (barsCanHide) Modifier.nestedScroll(bars) else Modifier) {
                                            DocumentHost(state.session, onSave = { if (active.dirty) save(active) }, onReload = { tabs.reload(active.id) })
                                        }
                                    }
                                }
                            }
                        }
                        is SessionState.Failed -> CenteredMessage(stringResource(R.string.ui_open_tab_failed, active.displayName, state.message))
                        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
            }
        }
    }

    if (fullScreen) {
        // Bottom left, in the row of an Office page's pencil button; the top has the hints and
        // the page's zoom buttons. It goes higher where the page has something in that corner: a
        // sheet's address box and tabs, the slide strip (upright phones only), the editing bar.
        val editing = officePage?.editing?.collectAsState()?.value == true
        val row = when {
            active?.kind == DocumentKind.SPREADSHEET -> 68
            active?.kind == DocumentKind.PRESENTATION && !wide -> 62
            else -> 8
        } + if (editing && active?.kind != DocumentKind.SPREADSHEET) 34 else 0
        val lift = with(density) { row.dp.roundToPx() } + WindowInsets.ime.getBottom(density)
        // Clear of a camera hole only if it is in this corner, not somewhere along the edge.
        val view = LocalView.current
        val hole = view.rootWindowInsets?.displayCutout?.boundingRectLeft
        val inTheWay = hole != null && !hole.isEmpty && hole.bottom > view.rootView.height - lift - with(density) { 72.dp.roundToPx() }
        val offset = IntOffset(if (inTheWay) hole!!.right else 0, -lift)
        // A popup is its own window, so it stays above an Office page's surface.
        Popup(alignment = AbsoluteAlignment.BottomLeft, offset = offset) {
            BesideCutout()
            Surface(
                Modifier.padding(12.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.6f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                IconButton(onClick = { fullScreen = false }) { Icon(Icons.Outlined.FullscreenExit, stringResource(R.string.ui_exit_full_screen)) }
            }
        }
    }
    extractFrom?.let { (tab, session) ->
        ExtractDialog(session, tab.displayName, tabs, page = (session as? PdfSession)?.let { it.pageInView.coerceIn(it.pageSizes.indices) }, onDismiss = { extractFrom = null })
    }
    pageImagesFor?.let { pdf ->
        PageImagesDialog(pdf, pdf.documentName, selection = null, onDismiss = { pageImagesFor = null })
    }
    if (showNewFile) {
        NewFileSheet(onCreate = { showNewFile = false; onNewFile(it) }, onDismiss = { showNewFile = false })
    }
    if (showSwitcher) {
        TabSwitcherSheet(
            tabs = tabList,
            activeId = active?.id,
            onSelect = { select(it); showSwitcher = false },
            onClose = ::requestClose,
            onMove = tabs::move,
            onDismiss = { showSwitcher = false },
            onOpen = { showSwitcher = false; onOpen() },
        )
    }
    confirmClose?.let { tab ->
        AlertDialog(
            onDismissRequest = { confirmClose = null },
            title = { Text(stringResource(R.string.ui_close_unsaved_title, tab.displayName)) },
            text = { Text(stringResource(R.string.ui_close_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = null
                    if (saveAdvice(tab) != null) {
                        saveAsNewTab = tab
                    } else {
                        scope.launch {
                            val result = tabs.save(tab.id)
                            if (result == SaveResult.Saved) tabs.close(tab.id) else handleSave(tab, result)
                        }
                    }
                }) { Text(stringResource(R.string.ui_save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmClose = null; tabs.close(tab.id) }) { Text(stringResource(R.string.ui_dont_save)) }
                    TextButton(onClick = { confirmClose = null }) { Text(stringResource(R.string.ui_cancel)) }
                }
            },
        )
    }
    conflictTab?.let { tab ->
        AlertDialog(
            onDismissRequest = { conflictTab = null },
            title = { Text(stringResource(R.string.ui_conflict_title)) },
            text = { Text(stringResource(R.string.ui_conflict_message, tab.displayName)) },
            confirmButton = {
                TextButton(onClick = {
                    conflictTab = null
                    scope.launch { handleSave(tab, tabs.overwrite(tab.id)) }
                }) { Text(stringResource(R.string.ui_overwrite)) }
            },
            dismissButton = {
                TextButton(onClick = { conflictTab = null; onSaveAs(tab.id, tab.displayName) }) { Text(stringResource(R.string.ui_save_as_copy)) }
            },
        )
    }
    noAccessTab?.let { tab ->
        AlertDialog(
            onDismissRequest = { noAccessTab = null },
            title = { Text(stringResource(R.string.ui_no_access_title)) },
            text = { Text(stringResource(R.string.ui_no_access_message, tab.displayName)) },
            confirmButton = {
                TextButton(onClick = {
                    noAccessTab = null
                    replacing = tab.id
                    pickOriginal.launch(DocumentKind.pickerMimeTypes)
                }) { Text(stringResource(R.string.ui_replace_original)) }
            },
            dismissButton = {
                TextButton(onClick = { noAccessTab = null; onSaveAs(tab.id, tab.displayName) }) { Text(stringResource(R.string.ui_save_as_copy)) }
            },
        )
    }
    otherFile?.let { (tab, other) ->
        ConfirmDialog(
            title = stringResource(R.string.ui_other_file_title, other.displayName),
            text = stringResource(R.string.ui_other_file_message, tab.displayName),
            confirm = stringResource(R.string.ui_replace),
            onConfirm = {
                otherFile = null
                scope.launch { handleSave(tab, tabs.replaceOriginal(tab.id, other.uri, confirmed = true)) }
            },
            onDismiss = { otherFile = null },
        )
    }
    saveAsNewTab?.let { tab ->
        val suggested = saveAdvice(tab)?.suggestedSaveName(tab.displayName) ?: tab.displayName
        SaveAsNewDialog(
            displayName = tab.displayName,
            suggestedName = suggested,
            onSaveAsNew = { saveAsNewTab = null; onSaveAs(tab.id, suggested) },
            onOverwrite = { saveAsNewTab = null; scope.launch { handleSave(tab, tabs.save(tab.id)) } },
            onDismiss = { saveAsNewTab = null },
        )
    }
    wordCount?.let { WordCountDialog(it, onDismiss = { wordCount = null }) }
    if (showLicenses) LicensesDialog(onDismiss = { showLicenses = false })
    if (showSettings) SettingsScreen(settings, onLicenses = { showLicenses = true }, onDismiss = { showSettings = false })
    confirmDiscard?.let { tab ->
        ConfirmDialog(
            title = stringResource(R.string.ui_discard_title, tab.displayName),
            text = stringResource(R.string.ui_discard_message),
            confirm = stringResource(R.string.ui_discard),
            onConfirm = { confirmDiscard = null; tabs.discardChanges(tab.id) },
            onDismiss = { confirmDiscard = null },
        )
    }
    if (confirmCloseAll) {
        val unsaved = tabList.count { it.dirty }
        ConfirmDialog(
            title = stringResource(R.string.ui_close_all_title),
            text = if (unsaved > 0) {
                pluralStringResource(R.plurals.ui_close_all_unsaved_message, unsaved, unsaved)
            } else {
                stringResource(R.string.ui_close_all_message, tabList.size)
            },
            confirm = stringResource(R.string.ui_close_all),
            onConfirm = { confirmCloseAll = false; showHome = false; tabs.closeAll() },
            onDismiss = { confirmCloseAll = false },
        )
    }
    if (confirmClearHome) {
        ConfirmDialog(
            title = stringResource(R.string.ui_clear_home_title),
            text = stringResource(R.string.ui_clear_home_message),
            confirm = stringResource(R.string.ui_clear),
            onConfirm = { confirmClearHome = false; tabs.clearHome() },
            onDismiss = { confirmClearHome = false },
        )
    }
}

@Composable
private fun TabCountChip(count: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.padding(horizontal = 4.dp)) {
        Text("$count", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun OverflowMenu(
    hasActive: Boolean,
    onOpen: () -> Unit,
    onNew: () -> Unit,
    onSaveAs: () -> Unit,
    onClose: () -> Unit,
    onWordCount: () -> Unit,
    onShare: (asPdf: Boolean) -> Unit,
    /** Shown for Office documents. */
    onExportPdf: (() -> Unit)?,
    /** Shown for PDFs. */
    onPageImages: (() -> Unit)?,
    /** Shown for PDFs and Office documents. */
    onExtract: (() -> Unit)?,
    @StringRes extractLabel: Int,
    onFullScreen: () -> Unit,
    /** Shown when the document has unsaved changes. */
    onDiscard: (() -> Unit)?,
    /** null hides the item (the app is light); otherwise whether this tab uses light pages. */
    lightPages: Boolean?,
    onLightPages: (Boolean) -> Unit,
    onCloseAll: (() -> Unit)?,
    onClearHome: (() -> Unit)?,
    onSettings: () -> Unit,
    onLicenses: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.ui_more)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ui_menu_open)) },
                leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                onClick = { expanded = false; onOpen() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ui_menu_new_file)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, null) },
                onClick = { expanded = false; onNew() },
            )
            if (hasActive) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_save_as)) },
                    leadingIcon = { Icon(Icons.Outlined.SaveAs, null) },
                    onClick = { expanded = false; onSaveAs() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, null) },
                    onClick = { expanded = false; onShare(false) },
                )
                onPageImages?.let { images ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_menu_save_pages_as_images)) },
                        leadingIcon = { Icon(Icons.Outlined.Image, null) },
                        onClick = { expanded = false; images() },
                    )
                }
                onExtract?.let { extract ->
                    DropdownMenuItem(
                        text = { Text(stringResource(extractLabel)) },
                        leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) },
                        onClick = { expanded = false; extract() },
                    )
                }
                onExportPdf?.let { export ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_menu_share_as_pdf)) },
                        leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null) },
                        onClick = { expanded = false; onShare(true) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_menu_export_as_pdf)) },
                        leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                        onClick = { expanded = false; export() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_full_screen)) },
                    leadingIcon = { Icon(Icons.Outlined.Fullscreen, null) },
                    onClick = { expanded = false; onFullScreen() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_word_count)) },
                    leadingIcon = { Icon(Icons.Outlined.Numbers, null) },
                    onClick = { expanded = false; onWordCount() },
                )
                if (lightPages != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_menu_light_pages)) },
                        leadingIcon = { Icon(Icons.Outlined.LightMode, null) },
                        trailingIcon = { Checkbox(checked = lightPages, onCheckedChange = null) },
                        onClick = { expanded = false; onLightPages(!lightPages) },
                    )
                }
                onDiscard?.let { discard ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ui_menu_discard_changes)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Undo, null) },
                        onClick = { expanded = false; discard() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_close_tab)) },
                    leadingIcon = { Icon(Icons.Outlined.Close, null) },
                    onClick = { expanded = false; onClose() },
                )
            }
            onCloseAll?.let { closeAll ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_close_all_tabs)) },
                    leadingIcon = { Icon(Icons.Outlined.ClearAll, null) },
                    onClick = { expanded = false; closeAll() },
                )
            }
            onClearHome?.let { clear ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_menu_clear_home)) },
                    leadingIcon = { Icon(Icons.Outlined.CleaningServices, null) },
                    onClick = { expanded = false; clear() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ui_settings)) },
                leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                onClick = { expanded = false; onSettings() },
            )
        }
    }
}

/** Lets the popup around this use the strip beside a camera hole, which Android keeps popups out of. */
@Composable
private fun BesideCutout() {
    val popup = LocalView.current.rootView
    SideEffect {
        val params = popup.layoutParams as? WindowManager.LayoutParams ?: return@SideEffect
        if (params.layoutInDisplayCutoutMode == WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS) return@SideEffect
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        popup.context.getSystemService(WindowManager::class.java).updateViewLayout(popup, params)
    }
}

/** Measures the content [extra] pixels taller than there is room for; the end goes off the screen. */
private fun Modifier.extraHeight(extra: Int) = if (extra <= 0) this else layout { measurable, constraints ->
    val height = constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = height + extra, maxHeight = height + extra))
    layout(placeable.width, height) { placeable.place(0, 0) }
}

/** True while a document is shown full screen; viewers hide their own toolbars then. */
val LocalFullScreen = staticCompositionLocalOf { false }

/** Hides the status and navigation bars while [fullScreen]; a swipe from an edge shows them briefly. */
@Composable
private fun FullScreenEffect(fullScreen: Boolean) {
    val view = LocalView.current
    DisposableEffect(fullScreen) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (fullScreen) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullScreen) controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** The app's name and caption, with its logo, for the top bar on Home. */
@Composable
private fun HomeTitle() {
    val name = @Composable { Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge) }
    val tagline = @Composable {
        Text(
            stringResource(R.string.app_tagline),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.libreon_logo), null, Modifier.size(if (shortWindow) 30.dp else 36.dp))
        if (shortWindow) {
            Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                name()
                tagline()
            }
        } else {
            Column(Modifier.padding(start = 10.dp)) {
                name()
                tagline()
            }
        }
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } },
    )
}

@Composable
private fun RestoredBanner(onKeep: () -> Unit, onDiscard: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ui_restored_banner_message), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.ui_discard)) }
            TextButton(onClick = onKeep) { Text(stringResource(R.string.ui_keep)) }
        }
    }
}

@Composable
fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
