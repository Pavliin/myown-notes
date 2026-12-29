package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.myown.core.text.FrontMatter
import app.myown.notes.NotesApp
import app.myown.notes.SortOrder
import app.myown.notes.data.Note
import app.myown.notes.data.NotesRepository
import app.myown.notes.data.Search
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Onglet de la liste : toutes, une étiquette, ou les notes partagées avec moi. */
sealed class Tab {
    abstract val label: String
    data object All : Tab() { override val label get() = tr(R.string.all) }
    data class Tag(val tag: String) : Tab() { override val label get() = tag }
    data object Shared : Tab() { override val label get() = tr(R.string.shared) }
}

data class ListState(
    val tabs: List<Tab> = listOf(Tab.All),
    val notes: List<Note> = emptyList(),
    val allTags: List<Pair<String, Int>> = emptyList(),
    val loaded: Boolean = false,
)

sealed class UiMessage {
    data class Deleted(val note: Note) : UiMessage()
    data class Error(val text: String) : UiMessage()
}

class NotesViewModel(val app: NotesApp) : ViewModel() {
    val repo: NotesRepository = app.repository
    val tab = MutableStateFlow<Tab>(Tab.All)
    val query = MutableStateFlow("")
    val messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val syncState = repo.state

    private val all: StateFlow<List<Note>?> = repo.notes.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<ListState> = combine(all, tab, query, app.prefs.pinnedTags, app.prefs.sort) { notes, t, q, pinned, sort ->
        val list = notes.orEmpty()
        val counts = list.flatMap { it.tags }.groupingBy { it }.eachCount().toList().sortedWith(compareBy({ -it.second }, { it.first.lowercase() }))
        val tagTabs = (pinned ?: counts.take(8).map { it.first }).map { Tab.Tag(it) }
        val tabs = listOf(Tab.All) + tagTabs + if (list.any { it.sharedWithMe || it.sharedOut }) listOf(Tab.Shared) else emptyList()
        val filtered = list.filter { n ->
            when (t) {
                Tab.All -> true
                is Tab.Tag -> n.tags.any { it.equals(t.tag, true) }
                Tab.Shared -> n.sharedWithMe || n.sharedOut
            }
        }.filter { n -> q.isBlank() || Search.matches(q, n.title + "\n" + n.content) }
        val sorted = when (sort) {
            SortOrder.MODIFIED -> filtered.sortedWith(compareBy({ !it.favorite }, { -it.modified }))
            SortOrder.TITLE -> filtered.sortedWith(compareBy({ !it.favorite }, { it.title.lowercase() }))
        }
        ListState(tabs, sorted, counts, notes != null)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, ListState())

    fun refresh() = viewModelScope.launch { repo.sync() }

    suspend fun newNote(): String {
        val t = tab.value
        val content = if (t is Tab.Tag) FrontMatter.withTags("", listOf(t.tag)) else ""
        return repo.create("", content).path
    }

    fun delete(path: String) = viewModelScope.launch { repo.delete(path)?.let { messages.tryEmit(UiMessage.Deleted(it)) } }
    fun restore(n: Note) = viewModelScope.launch { repo.restore(n) }
    fun setFavorite(path: String, v: Boolean) = viewModelScope.launch { repo.setFavorite(path, v) }
}
