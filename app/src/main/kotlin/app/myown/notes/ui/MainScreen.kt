package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.InputChip
import androidx.compose.material3.LocalContentColor
import app.myown.notes.data.Pending
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.myown.core.android.ui.EmptyState
import app.myown.core.android.util.Dates
import app.myown.notes.data.Note
import app.myown.notes.data.NotesRepository
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: NotesViewModel, onOpen: (String, Boolean) -> Unit, onSettings: () -> Unit) {
    val state by vm.state.collectAsState()
    val tab by vm.tab.collectAsState()
    val query by vm.query.collectAsState()
    val sync by vm.syncState.collectAsState()
    val grid by vm.app.prefs.grid.collectAsState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val folder by vm.folder.collectAsState()
    var folderMenu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        vm.messages.collect { m ->
            when (m) {
                is UiMessage.Deleted -> if (snackbar.showSnackbar(tr(R.string.x_deleted, m.note.title), tr(R.string.cancel), withDismissAction = true) == SnackbarResult.ActionPerformed) vm.restore(m.note)
                is UiMessage.Error -> snackbar.showSnackbar(m.text)
            }
        }
    }
    LaunchedEffect(sync) {
        when (val s = sync) {
            is NotesRepository.SyncState.Failed -> if (s.unsent && s.message != vm.announcedFailure) {
                vm.announcedFailure = s.message
                snackbar.showSnackbar(tr(R.string.notes_not_sent_x, s.message), withDismissAction = true, duration = SnackbarDuration.Long)
            }
            NotesRepository.SyncState.Idle -> vm.announcedFailure = null
            NotesRepository.SyncState.Running -> {}
        }
    }
    // Dossier vidé ou renommé ailleurs : ne pas rester sur une liste vide sans raison visible.
    LaunchedEffect(state.folders) { if (state.loaded && !folder.isNullOrEmpty() && folder !in state.folders) vm.folder.value = null }
    LaunchedEffect(state.tabs) { if (tab !in state.tabs) vm.tab.value = Tab.All }

    Scaffold(
        topBar = {
            Column {
                if (searching) {
                    TopAppBar(
                        navigationIcon = { IconButton(onClick = { searching = false; vm.query.value = "" }) { Icon(Icons.Outlined.ArrowBack, tr(R.string.close_search)) } },
                        title = {
                            TextField(query, { vm.query.value = it }, placeholder = { Text(tr(R.string.search_notes)) }, singleLine = true,
                                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                        },
                        actions = { if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Outlined.Close, tr(R.string.clear)) } },
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                } else {
                    TopAppBar(
                        title = { Text(tr(R.string.notes)) },
                        actions = {
                            (sync as? NotesRepository.SyncState.Failed)?.let { f ->
                                IconButton(onClick = { scope.launch { snackbar.showSnackbar(f.message, withDismissAction = true) } }) {
                                    Icon(Icons.Outlined.CloudOff, if (f.unsent) tr(R.string.sending_failed) else tr(R.string.offline), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (state.folders.isNotEmpty()) Box {
                                IconButton(onClick = { folderMenu = true }) { Icon(Icons.Outlined.Folder, tr(R.string.filter_by_folder), tint = if (folder != null) MaterialTheme.colorScheme.primary else LocalContentColor.current) }
                                DropdownMenu(folderMenu, { folderMenu = false }) {
                                    (listOf(null, "") + state.folders).forEach { f ->
                                        DropdownMenuItem(text = { Text(folderLabel(f)) }, onClick = { vm.folder.value = f; folderMenu = false },
                                            trailingIcon = if (f == folder) ({ Icon(Icons.Outlined.Check, tr(R.string.selected)) }) else null)
                                    }
                                }
                            }
                            IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, tr(R.string.search)) }
                            IconButton(onClick = { vm.app.prefs.setGrid(!grid) }) { Icon(if (grid) Icons.Outlined.ViewAgenda else Icons.Outlined.GridView, if (grid) tr(R.string.list_view) else tr(R.string.grid_view)) }
                            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, tr(R.string.settings)) }
                        },
                    )
                }
                if (folder != null) InputChip(selected = true, onClick = { vm.folder.value = null }, label = { Text(folderLabel(folder)) }, modifier = Modifier.padding(horizontal = 12.dp),
                    leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp)) }, trailingIcon = { Icon(Icons.Outlined.Close, tr(R.string.show_all_folders), Modifier.size(18.dp)) })
                if (state.tabs.size > 1) {
                    PrimaryScrollableTabRow(selectedTabIndex = state.tabs.indexOf(tab).coerceAtLeast(0), edgePadding = 12.dp, divider = {}) {
                        state.tabs.forEach { t ->
                            Tab(selected = t == tab, onClick = { vm.tab.value = t }, text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (t == Tab.Shared) { Icon(Icons.Outlined.People, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
                                    Text(if (t is Tab.Tag) "#" + t.label else t.label)
                                }
                            })
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { scope.launch { onOpen(vm.newNote(), true) } }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(tr(R.string.note)) })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        PullToRefreshBox(isRefreshing = sync is NotesRepository.SyncState.Running, onRefresh = { vm.refresh() }, modifier = Modifier.padding(pad).fillMaxSize()) {
            if (state.loaded && state.notes.isEmpty()) {
                EmptyState(Icons.AutoMirrored.Outlined.StickyNote2,
                    if (query.isNotBlank()) tr(R.string.no_results) else if (tab == Tab.Shared) tr(R.string.no_shared_notes) else tr(R.string.no_notes),
                    if (query.isBlank() && tab == Tab.All && folder == null) tr(R.string.tap_note_to_start) else null)
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(if (grid) 2 else 1),
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalItemSpacing = 10.dp,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(state.notes, key = { it.path }) { n -> NoteCard(n, grid, onClick = { onOpen(n.path, false) }, onDelete = { vm.delete(n.path) }, onFavorite = { vm.setFavorite(n.path, !n.favorite) }) }
                }
            }
        }
    }
}

private fun folderLabel(f: String?) = when { f == null -> tr(R.string.all_folders); f.isEmpty() -> tr(R.string.no_folder); else -> f }

fun Note.showUnseen() = (sharedWithMe || sharedOut || followed) && unseen

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun NoteCard(n: Note, grid: Boolean, onClick: () -> Unit, onDelete: () -> Unit, onFavorite: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val preview = remember(n.content) {
        n.body.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() && !Md.isDecoration(it) }.dropWhile { Md.plain(it) == n.title }.take(if (grid) 8 else 3).map(Md::plain).toList()
    }
    Box {
        Card(
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menu = true }),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (n.showUnseen()) { Surface(shape = CircleShape, color = cs.tertiary, modifier = Modifier.size(8.dp)) {}; Spacer(Modifier.width(6.dp)) }
                    Text(n.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (n.pending != Pending.NONE) { Icon(Icons.Outlined.CloudUpload, tr(R.string.not_sent_yet), Modifier.size(16.dp), tint = cs.onSurfaceVariant); Spacer(Modifier.width(4.dp)) }
                    if (n.favorite) Icon(Icons.Filled.Star, tr(R.string.favourite), Modifier.size(16.dp), tint = cs.primary)
                }
                preview.forEach { l ->
                    Text(l, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = if (grid) 2 else 1, overflow = TextOverflow.Ellipsis)
                }
                val tags = n.tags
                if (tags.isNotEmpty() || n.category.isNotEmpty() || n.sharedWithMe || n.sharedOut || n.followed) {
                    Spacer(Modifier.size(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (n.sharedWithMe || n.sharedOut) Icon(Icons.Outlined.People, if (n.sharedWithMe) tr(R.string.shared_with_me) else tr(R.string.shared_2), Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                        if (n.followed) Icon(Icons.Outlined.Visibility, tr(R.string.followed), Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                        if (n.category.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Folder, tr(R.string.folder), Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                            Spacer(Modifier.width(3.dp))
                            Text(n.category, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        tags.take(4).forEach { t ->
                            Surface(shape = RoundedCornerShape(6.dp), color = cs.secondaryContainer) {
                                Text("#$t", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
                if (!grid) Text(Dates.relativeDay(Instant.ofEpochMilli(n.modified).atZone(ZoneId.systemDefault()).toLocalDate()) + (n.owner?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(if (n.favorite) tr(R.string.remove_from_favourites) else tr(R.string.add_to_favourites)) }, onClick = { menu = false; onFavorite() })
            if (!n.sharedWithMe) DropdownMenuItem(text = { Text(tr(R.string.delete)) }, onClick = { menu = false; onDelete() })
        }
    }
}
