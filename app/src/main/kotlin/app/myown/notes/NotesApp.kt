package app.myown.notes

import app.myown.core.android.util.Tr
import app.myown.core.android.util.tr
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.myown.core.android.auth.AccountStore
import app.myown.core.android.ui.UiPrefs
import app.myown.core.android.util.ReminderHost
import app.myown.notes.data.Note
import app.myown.notes.data.LiveFollowService
import app.myown.notes.data.NoteImages
import app.myown.notes.widget.NoteWidget
import app.myown.notes.data.NotesDb
import app.myown.notes.data.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class NotesApp : Application(), ReminderHost {
    val userAgent by lazy { "MyOwn Notes/${BuildConfig.VERSION_NAME} (Android)" }
    val store by lazy { AccountStore(this, userAgent) }
    val uiPrefs by lazy { UiPrefs(this) }
    val prefs by lazy { NotesPrefs(this) }
    val db by lazy { NotesDb.create(this) }
    val images by lazy { NoteImages(this) { store.client() } }
    val repository by lazy { NotesRepository(this, db, store) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poll: Job? = null

    override fun onCreate() {
        super.onCreate()
        Tr.init(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (store.current.value == null) return
                repository.requestSync()
                // Appli ouverte : les notes suivies sont vérifiées toutes les 20 secondes.
                poll = scope.launch { while (isActive) { delay(20_000); repository.refreshFollowed() } }
            }
            override fun onStop(owner: LifecycleOwner) { poll?.cancel(); poll = null }
        })
        if (store.current.value != null) repository.schedulePeriodic()
        // Tout changement d'une note (saisie, synchro, suivi) ou du suivi en direct se voit dans le widget.
        @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
        scope.launch {
            store.current.map { it != null }.distinctUntilChanged()
                .flatMapLatest { signedIn -> if (signedIn) combine(repository.notes, LiveFollowService.running) { n, live -> n to live } else emptyFlow() }
                .debounce(300).collect { NoteWidget.refresh(this@NotesApp) }
        }
    }

    override fun rescheduleReminders() {}
    override val notificationIcon: Int get() = R.drawable.ic_notification
    override fun launchIntent(context: Context, deepLink: String?): Intent = Launch.open(context, deepLink)
}

/** Le nom de chaque tri est enregistré dans les réglages : ne pas renommer. */
enum class SortOrder(private val labelRes: Int) {
    MODIFIED(R.string.sort_newest_first),
    MODIFIED_ASC(R.string.sort_oldest_first),
    TITLE(R.string.sort_title_a_z),
    TITLE_DESC(R.string.sort_title_z_a);

    val label: String get() = tr(labelRes)
}

/** Trie les notes, favoris toujours en premier. */
fun sortNotes(notes: List<Note>, sort: SortOrder): List<Note> {
    return when (sort) {
        SortOrder.MODIFIED -> notes.sortedWith(compareByDescending<Note> { it.favorite }.thenByDescending { it.modified })
        SortOrder.MODIFIED_ASC -> notes.sortedWith(compareByDescending<Note> { it.favorite }.thenBy { it.modified })
        SortOrder.TITLE -> notes.sortedWith(compareByDescending<Note> { it.favorite }.thenBy { it.title.lowercase() })
        SortOrder.TITLE_DESC -> notes.sortedWith(compareByDescending<Note> { it.favorite }.thenByDescending { it.title.lowercase() })
    }
}

class NotesPrefs(context: Context) {
    private val p = context.getSharedPreferences("notes", Context.MODE_PRIVATE)
    /** Étiquettes affichées en onglets (null = automatique : les plus utilisées). */
    val pinnedTags = MutableStateFlow(p.getString("pinned", null)?.split('\u0001')?.filter { it.isNotEmpty() })
    val sort = MutableStateFlow(runCatching { SortOrder.valueOf(p.getString("sort", "")!!) }.getOrDefault(SortOrder.MODIFIED))
    val grid = MutableStateFlow(p.getBoolean("grid", true))

    fun setPinned(tags: List<String>?) { p.edit().putString("pinned", tags?.joinToString("\u0001")).apply(); pinnedTags.value = tags }
    fun setSort(s: SortOrder) { p.edit().putString("sort", s.name).apply(); sort.value = s }
    fun setGrid(g: Boolean) { p.edit().putBoolean("grid", g).apply(); grid.value = g }
}
