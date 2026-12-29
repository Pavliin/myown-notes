package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.myown.core.text.FrontMatter
import app.myown.notes.NotesApp
import app.myown.notes.data.Note
import app.myown.notes.data.NotesRepository
import app.myown.notes.data.Search
import app.myown.notes.sortNotes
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
    /** Dossiers existants, à proposer pour ranger une note. */
    val folders: List<String> = emptyList(),
    val loaded: Boolean = false,
)

sealed class UiMessage {
    data class Deleted(val note: Note) : UiMessage()
    data class Error(val text: String) : UiMessage()
}

internal fun inFolder(n: Note, folder: String?): Boolean =
    folder == null || n.category == folder || (folder.isNotEmpty() && n.category.startsWith("$folder/"))

/** Dossiers des notes et leurs dossiers parents, triés. */
internal fun folders(notes: List<Note>): List<String> = notes.filter { !it.sharedWithMe && it.category.isNotEmpty() }
    .flatMap { n -> n.category.split('/').runningReduce { a, b -> "$a/$b" } }.distinct().sortedBy { it.lowercase() }

class NotesViewModel(val app: NotesApp) : ViewModel() {
    val repo: NotesRepository = app.repository
    val tab = MutableStateFlow<Tab>(Tab.All)
    val query = MutableStateFlow("")
    /** Dossier affiché avec ses sous-dossiers, "" pour les notes sans dossier, null pour toutes. */
    val folder = MutableStateFlow<String?>(null)
    val messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val syncState = repo.state

    private val all: StateFlow<List<Note>?> = repo.notes.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<ListState> = combine(all, tab, combine(query, folder) { q, f -> q to f }, app.prefs.pinnedTags, app.prefs.sort) { notes, t, (q, folder), pinned, sort ->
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
        }.filter { n -> inFolder(n, folder) }.filter { n -> q.isBlank() || Search.matches(q, n.title + "\n" + n.content) }
        val sorted = sortNotes(filtered, sort)
        ListState(tabs, sorted, counts, folders(list), notes != null)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, ListState())

    /** Dernier échec d'envoi annoncé : le même message ne revient pas à chaque nouvel essai. */
    var announcedFailure: String? = null

    fun refresh() = viewModelScope.launch { repo.sync() }

    suspend fun newNote(): String {
        val t = tab.value
        val content = if (t is Tab.Tag) FrontMatter.withTags("", listOf(t.tag)) else ""
        return repo.create("", content, folder.value.orEmpty()).path
    }

    fun delete(path: String) = viewModelScope.launch { repo.delete(path)?.let { messages.tryEmit(UiMessage.Deleted(it)) } }
    fun restore(n: Note) = viewModelScope.launch { repo.restore(n) }
    fun setFavorite(path: String, v: Boolean) = viewModelScope.launch { repo.setFavorite(path, v) }
}
