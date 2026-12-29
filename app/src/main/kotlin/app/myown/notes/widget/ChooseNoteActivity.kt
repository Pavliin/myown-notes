package app.myown.notes.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.lifecycleScope
import app.myown.core.android.ui.EmptyState
import app.myown.core.android.ui.MyOwnTheme
import app.myown.core.android.util.tr
import app.myown.notes.NotesApp
import app.myown.notes.R
import app.myown.notes.data.Note
import app.myown.notes.ui.MainActivity
import app.myown.notes.ui.Md
import kotlinx.coroutines.launch

/** Choix de la note, à la pose du widget ou plus tard (appui long, « Reconfigurer »). */
class ChooseNoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as NotesApp
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Retour sans choisir : le widget n'est pas posé.
        setResult(Activity.RESULT_CANCELED, result(id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        if (app.store.current.value == null) { startActivity(Intent(this, MainActivity::class.java)); finish(); return }
        enableEdgeToEdge()
        setContent {
            MyOwnTheme(app.uiPrefs) {
                val notes by app.repository.notes.collectAsState(null)
                notes?.let { ChooseNote(it, ::choose) }
            }
        }
    }

    private fun result(id: Int) = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    private fun choose(note: Note) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        lifecycleScope.launch {
            val glanceId = GlanceAppWidgetManager(this@ChooseNoteActivity).getGlanceIdBy(id)
            updateAppWidgetState(this@ChooseNoteActivity, glanceId) { it[NoteWidget.NOTE] = note.path }
            NoteWidget().update(this@ChooseNoteActivity, glanceId)
            setResult(Activity.RESULT_OK, result(id))
            finish()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChooseNote(notes: List<Note>, onChoose: (Note) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(tr(R.string.choose_a_note)) }) }) { pad ->
        if (notes.isEmpty()) EmptyState(Icons.AutoMirrored.Outlined.StickyNote2, tr(R.string.no_notes), modifier = Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(notes, key = { it.path }) { n ->
                ListItem(
                    headlineContent = { Text(n.title) },
                    supportingContent = {
                        val first = n.body.lineSequence().firstOrNull { it.isNotBlank() && !Md.isDecoration(it) }?.let(Md::plain)
                        Text(listOfNotNull(n.category.ifEmpty { null }, first).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    modifier = Modifier.clickable { onChoose(n) },
                )
            }
        }
    }
}
