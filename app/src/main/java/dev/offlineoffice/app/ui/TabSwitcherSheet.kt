// SPDX-License-Identifier: GPL-3.0-or-later
package dev.offlineoffice.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.offlineoffice.app.R
import dev.offlineoffice.app.data.TabEntity

/** Phone-sized document switcher: every open tab with type, unsaved marker and close. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabSwitcherSheet(
    tabs: List<TabEntity>,
    activeId: String?,
    onSelect: (String) -> Unit,
    onClose: (TabEntity) -> Unit,
    onMove: (String, Int) -> Unit,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val showFilter = tabs.size > 5
    val terms = if (showFilter) query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } else emptyList()
    val isFiltering = showFilter && terms.isNotEmpty()
    val displayedTabs = if (isFiltering) {
        tabs.filter { tab -> terms.all { term -> tab.displayName.contains(term, ignoreCase = true) } }
    } else {
        tabs
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ui_switcher_title, tabs.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpen) {
                Icon(Icons.Outlined.Add, null)
                Text(stringResource(R.string.ui_open))
            }
        }
        if (showFilter) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text(stringResource(R.string.ui_switcher_search_placeholder)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Clear, stringResource(R.string.ui_clear)) } }
                } else null,
                singleLine = true,
            )
        }
        LazyColumn(Modifier.padding(bottom = 24.dp)) {
            itemsIndexed(displayedTabs, key = { _, t -> t.id }) { index, tab ->
                ListItem(
                    modifier = Modifier.padding(horizontal = 8.dp).clickable(role = Role.Button) { onSelect(tab.id) },
                    colors = if (tab.id == activeId) {
                        ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        ListItemDefaults.colors()
                    },
                    leadingContent = { Icon(tab.kind.icon, null) },
                    headlineContent = {
                        Text(tab.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = if (tab.dirty) ({ Text(stringResource(R.string.ui_unsaved_changes)) }) else null,
                    trailingContent = {
                        Row {
                            if (!isFiltering) {
                                if (index > 0) IconButton(onClick = { onMove(tab.id, index - 1) }) { Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.ui_move_up)) }
                                if (index < tabs.lastIndex) IconButton(onClick = { onMove(tab.id, index + 1) }) { Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.ui_move_down)) }
                            }
                            IconButton(onClick = { onClose(tab) }) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_switcher_close_tab, tab.displayName)) }
                        }
                    },
                )
            }
        }
    }
}
