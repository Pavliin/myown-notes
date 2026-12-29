package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.myown.core.android.auth.LoginScreen
import app.myown.core.android.ui.MyOwnTheme
import app.myown.core.android.ui.SectionHeader
import app.myown.core.android.ui.SettingsScreen
import app.myown.notes.BuildConfig
import app.myown.notes.Launch
import app.myown.notes.NotesApp
import app.myown.notes.SortOrder
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pending = mutableStateOf<Launch?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as NotesApp
        // Recréée (rotation, retour après une mise en veille) : la demande a déjà été traitée.
        if (savedInstanceState == null) pending.value = Launch.of(intent)
        // Autorisation des notifications demandée une fois connecté, pas par-dessus l'écran de connexion.
        val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
        setContent {
            MyOwnTheme(app.uiPrefs) {
                val account by app.store.current.collectAsState()
                if (account == null) {
                    LoginScreen(tr(R.string.notes), Icons.AutoMirrored.Outlined.StickyNote2, app.store, app.userAgent)
                } else {
                    LaunchedEffect(account) { if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS); app.repository.requestSync(); app.repository.schedulePeriodic() }
                    AppNav(app, pending)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Launch.of(intent)?.let { pending.value = it }
    }
}

@Composable
private fun AppNav(app: NotesApp, pending: MutableState<Launch?>) {
    val nav = rememberNavController()
    val vm: NotesViewModel = viewModel(factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = NotesViewModel(app) as T
    })
    val scope = rememberCoroutineScope()
    LaunchedEffect(pending.value) {
        val launch = pending.value ?: return@LaunchedEffect
        // Oubliée d'abord : une seule note par partage, même si l'écran est recréé pendant l'enregistrement.
        pending.value = null
        scope.launch {
            val (path, edit) = when (launch) {
                is Launch.Open -> launch.path to false
                Launch.New -> vm.newNote() to true
                is Launch.Shared -> app.repository.create(launch.title, launch.content).path to false
            }
            // La note remplace ce qui était ouvert, retour = liste.
            nav.navigate("note?path=${Uri.encode(path)}&edit=$edit") { popUpTo("main") }
        }
    }
    NavHost(nav, startDestination = "main") {
        composable("main") {
            MainScreen(vm, onOpen = { p, isNew -> nav.navigate("note?path=${Uri.encode(p)}&edit=$isNew") }, onSettings = { nav.navigate("settings") })
        }
        composable(
            "note?path={path}&edit={edit}",
            arguments = listOf(
                navArgument("path") { type = NavType.StringType },
                navArgument("edit") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { e ->
            NoteScreen(vm, e.arguments!!.getString("path")!!, e.arguments!!.getBoolean("edit"), onClose = { nav.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(
                app.store, app.uiPrefs, BuildConfig.VERSION_NAME,
                onBack = { nav.popBackStack() },
                onLogout = { scope.launch { app.repository.clearLocal(); app.images.clear(); app.store.clear() } },
            ) { NotesSettings(app, vm) }
        }
    }
}

@Composable
private fun NotesSettings(app: NotesApp, vm: NotesViewModel) {
    val state by vm.state.collectAsState()
    val pinned by app.prefs.pinnedTags.collectAsState()
    val sort by app.prefs.sort.collectAsState()
    var sortMenu by remember { mutableStateOf(false) }
    SectionHeader(tr(R.string.notes))
    ListItem(headlineContent = { Text(tr(R.string.notes_folder)) }, supportingContent = { Text(app.repository.notesRoot + tr(R.string.set_in_notes_on_the_web)) })
    Box {
        ListItem(headlineContent = { Text(tr(R.string.sort)) }, supportingContent = { Text(sort.label) }, modifier = Modifier.clickable { sortMenu = true })
        DropdownMenu(sortMenu, { sortMenu = false }) {
            SortOrder.entries.forEach { s -> DropdownMenuItem(text = { Text(s.label) }, onClick = { app.prefs.setSort(s); sortMenu = false }) }
        }
    }
    SectionHeader(tr(R.string.tabs))
    ListItem(
        headlineContent = { Text(tr(R.string.automatic)) },
        supportingContent = { Text(tr(R.string.the_8_most_used_tags)) },
        trailingContent = { Switch(pinned == null, { auto -> app.prefs.setPinned(if (auto) null else state.allTags.take(8).map { it.first }) }) },
    )
    if (pinned != null) state.allTags.forEach { (tag, count) ->
        val on = tag in pinned!!
        ListItem(
            headlineContent = { Text("#$tag") },
            supportingContent = { Text(if (count == 1) tr(R.string.n1_note) else "$count notes") },
            trailingContent = { Switch(on, { v -> app.prefs.setPinned(if (v) pinned!! + tag else pinned!! - tag) }) },
            modifier = Modifier.clickable { app.prefs.setPinned(if (on) pinned!! - tag else pinned!! + tag) },
        )
    }
}
