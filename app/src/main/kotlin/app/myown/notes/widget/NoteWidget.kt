package app.myown.notes.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import app.myown.core.android.util.tr
import app.myown.notes.Launch
import app.myown.notes.NotesApp
import app.myown.notes.R
import app.myown.notes.data.LiveFollowService
import app.myown.notes.data.Note
import app.myown.notes.data.Pending
import app.myown.notes.ui.Md
import app.myown.notes.ui.MdBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Une ligne du widget. [raw] : la ligne exacte du texte, pour ne cocher que celle qui a été montrée. */
internal data class WidgetLine(val line: Int, val text: String, val raw: String, val indent: Int = 0, val checked: Boolean? = null, val heading: Boolean = false)

/** Texte de la note pour le widget : cases, puis le reste en texte simple, sans les lignes vides. */
internal fun widgetLines(body: String, title: String): List<WidgetLine> {
    val raw = body.split('\n')
    return Md.parse(body).flatMap { b ->
        when (b) {
            is MdBlock.Task -> listOf(WidgetLine(b.line, Md.plain("- " + b.text).removePrefix("• "), raw[b.line], b.indent, b.checked))
            is MdBlock.Heading -> if (b.text.trim() == title.trim()) emptyList() else listOf(WidgetLine(b.line, Md.plain(raw[b.line]), raw[b.line], heading = true))
            is MdBlock.Code -> b.lines.mapIndexed { i, l -> WidgetLine(b.line + 1 + i, l, l) }
            is MdBlock.Table -> b.rows.indices.map { r -> WidgetLine(b.lineOf(r), Md.plain("|" + b.rows[r].joinToString("|")), raw[b.lineOf(r)], heading = r == 0) }
            is MdBlock.Bullet -> listOf(WidgetLine(b.line, Md.plain(raw[b.line].trimStart()), raw[b.line], b.indent))
            is MdBlock.Rule, is MdBlock.Blank -> emptyList()
            is MdBlock.Image -> listOf(WidgetLine(b.line, b.alt.ifBlank { tr(R.string.image) }, raw[b.line]))
            else -> listOf(WidgetLine(b.line, Md.plain(raw[b.line]), raw[b.line]))
        }
    }.distinctBy { it.line }.take(150)
}

/** Une note choisie à la pose du widget, avec ses cases à cocher et le suivi en direct. */
class NoteWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NotesApp
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val first = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[NOTE]?.let { app.repository.dao.observeOne(it).first() }
        provideContent {
            // Le chemin est relu dans l'état du widget : il suit la note renommée.
            val path = currentState<Preferences>()[NOTE]
            val note by remember(path) { app.repository.dao.observeOne(path.orEmpty()).map { it } }.collectAsState(first)
            val live by LiveFollowService.running.collectAsState()
            GlanceTheme { NoteContent(note?.takeIf { it.path == path && it.pending != Pending.DELETE }, live, choose(context, widgetId)) }
        }
    }

    companion object {
        internal val NOTE = stringPreferencesKey("note")

        private fun choose(context: Context, widgetId: Int) =
            Intent(context, ChooseNoteActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

        /** Sans effet s'il n'y a pas de widget ; un widget en échec ne doit jamais empêcher un enregistrement. */
        suspend fun refresh(context: Context) = quietly { NoteWidget().updateAll(context) }

        /** La note [from] s'appelle maintenant [to] : les widgets qui la montrent la suivent. */
        suspend fun follow(context: Context, from: String, to: String) = quietly {
            GlanceAppWidgetManager(context).getGlanceIds(NoteWidget::class.java).forEach { id ->
                if (getAppWidgetState(context, PreferencesGlanceStateDefinition, id)[NOTE] == from) {
                    updateAppWidgetState(context, id) { it[NOTE] = to }
                    NoteWidget().update(context, id)
                }
            }
        }

        private suspend fun quietly(action: suspend () -> Unit) {
            try { action() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        }
    }
}

private val LINE = ActionParameters.Key<Int>("line")
private val RAW = ActionParameters.Key<String>("raw")

/** Coche ou décoche la case montrée, si elle est toujours dans la note telle quelle. */
class ToggleLine : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val path = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)[NoteWidget.NOTE] ?: return
        (context.applicationContext as NotesApp).repository.toggleTask(path, parameters[LINE] ?: return, parameters[RAW] ?: return)
        NoteWidget().update(context, glanceId)
    }
}

@Composable
internal fun NoteContent(note: Note?, live: Boolean, choose: Intent) {
    val context = LocalContext.current
    val frame = GlanceModifier.fillMaxSize().appWidgetBackground().background(GlanceTheme.colors.widgetBackground).cornerRadius(16.dp)
    if (note == null) {
        Box(frame.padding(16.dp).clickable(actionStartActivity(choose)), contentAlignment = Alignment.Center) {
            Text(tr(R.string.widget_note_gone), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
        }
        return
    }
    val open = actionStartActivity(Launch.open(context, note.path))
    val following = live && note.followed
    val lines = widgetLines(note.body, note.title)
    Column(frame.padding(start = 8.dp, top = 4.dp, end = 4.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(note.title, maxLines = 1, modifier = GlanceModifier.defaultWeight().padding(horizontal = 8.dp, vertical = 12.dp).clickable(open),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium))
            Icon(if (following) R.drawable.ic_stop else R.drawable.ic_live, tr(if (following) R.string.stop_live_follow else R.string.start_live_follow), following,
                if (following) actionStartService(LiveFollowService.stopIntent(context)) else actionStartService(LiveFollowService.startIntent(context, note.path), isForegroundService = true))
        }
        if (lines.isEmpty()) Text(tr(R.string.empty_note), modifier = GlanceModifier.fillMaxSize().padding(8.dp).clickable(open), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp))
        else LazyColumn(GlanceModifier.fillMaxSize()) { items(lines) { LineRow(it, note.canWrite, open) } }
    }
}

@Composable
private fun Icon(image: Int, label: String, active: Boolean, action: Action) {
    Box(GlanceModifier.size(48.dp).clickable(action), contentAlignment = Alignment.Center) {
        Image(ImageProvider(image), label, GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(if (active) GlanceTheme.colors.error else GlanceTheme.colors.primary))
    }
}

@Composable
private fun LineRow(l: WidgetLine, writable: Boolean, open: Action) {
    Row(GlanceModifier.fillMaxWidth().padding(start = (l.indent.coerceAtMost(4) * 16).dp), verticalAlignment = Alignment.CenterVertically) {
        if (l.checked != null) {
            val box = GlanceModifier.size(width = 40.dp, height = 44.dp)
            Box(if (writable) box.clickable(actionRunCallback<ToggleLine>(actionParametersOf(LINE to l.line, RAW to l.raw))) else box, contentAlignment = Alignment.Center) {
                Image(ImageProvider(if (l.checked) R.drawable.ic_box_checked else R.drawable.ic_box), (if (l.checked) tr(R.string.checked) else tr(R.string.unchecked)) + " : " + l.text, GlanceModifier.size(22.dp),
                    colorFilter = ColorFilter.tint(if (writable) GlanceTheme.colors.primary else GlanceTheme.colors.outline))
            }
        }
        Text(l.text, maxLines = 3, modifier = GlanceModifier.defaultWeight().padding(horizontal = if (l.checked == null) 8.dp else 0.dp, vertical = 4.dp).clickable(open), style = TextStyle(
            color = if (l.checked == true) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onSurface, fontSize = 14.sp,
            fontWeight = if (l.heading) FontWeight.Medium else FontWeight.Normal, textDecoration = if (l.checked == true) TextDecoration.LineThrough else TextDecoration.None,
        ))
    }
}

class NoteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NoteWidget()
}
