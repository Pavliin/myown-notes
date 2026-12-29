package app.myown.notes

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.myown.notes.data.Note
import app.myown.notes.data.Pending
import app.myown.notes.ui.FolderDialog
import app.myown.notes.ui.MarkdownView
import app.myown.notes.ui.NoteCard
import app.myown.notes.ui.folders
import app.myown.notes.ui.inFolder
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import app.myown.notes.widget.ChooseNote
import app.myown.notes.widget.NoteContent
import app.myown.notes.widget.widgetLines
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Écrans avec un Android simulé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private fun note(title: String, category: String = "", content: String = "", pending: Int = Pending.NONE) =
        Note("Notes/$title.md", title, category, content, content, "1", 0, false, pending)

    private fun card(n: Note) = compose.setContent { NoteCard(n, true, {}, {}, {}) }

    @Test fun pendingNoteShowsAnIcon() {
        card(note("Courses", pending = Pending.UPSERT))
        compose.onNodeWithContentDescription("Pas encore envoyée").assertExists()
    }

    @Test fun sentNoteShowsNoIcon() {
        card(note("Courses"))
        compose.onNodeWithContentDescription("Pas encore envoyée").assertDoesNotExist()
    }

    @Test fun foldersIncludeParents() =
        assertEquals(listOf("Maison", "Maison/Cuisine", "Travail"), folders(listOf(note("a", "Maison/Cuisine"), note("b", "Travail"), note("c"))))

    @Test fun folderDialogShowsTheCurrentFolder() {
        val picked = mutableListOf<String>()
        compose.setContent { FolderDialog(listOf("Maison", "Travail"), "Maison", {}, { picked += it }) }
        compose.onNodeWithText("Maison").assertIsSelected()
        compose.onNodeWithText("Aucun dossier").performClick()
        assertEquals(listOf(""), picked)
    }

    // ------------------------------------------------------------ Dossiers (NOT-11)

    @Test fun cardShowsTheFolder() {
        card(note("Travaux", "Maison/Cuisine"))
        compose.onNodeWithText("Maison/Cuisine").assertExists()
    }

    @Test fun folderFilterIncludesSubfolders() {
        val notes = listOf(note("a", "Maison"), note("b", "Maison/Cuisine"), note("c", "Maisonnette"), note("d"))
        fun shown(f: String?) = notes.filter { inFolder(it, f) }.joinToString("") { it.title }
        assertEquals("abcd", shown(null)); assertEquals("d", shown("")); assertEquals("ab", shown("Maison")); assertEquals("b", shown("Maison/Cuisine"))
    }

    // ------------------------------------------------------------ Tableaux et images (NOT-16, NOT-17)

    @Test fun tableIsDrawnInColumns() {
        compose.setContent { MarkdownView("| Plat | Prix |\n|---|---|\n| Riz complet du marché | 3 |", setOf(2), null) }
        val head = compose.onNodeWithText("Prix").getUnclippedBoundsInRoot(); val cell = compose.onNodeWithText("3").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("Riz complet du marché").getUnclippedBoundsInRoot()
        assertEquals(head.left, cell.left)
        assertTrue(cell.top > head.top && first.right < cell.left)
    }

    @Test fun missingImageShowsItsText() {
        compose.setContent { MarkdownView("![le port](port.png)", emptySet(), null) }
        compose.onNodeWithText("le port").assertExists()
        compose.onNodeWithContentDescription("Image non disponible").assertExists()
    }

    @Test fun imageReplacesItsText() {
        compose.setContent { MarkdownView("![le port](port.png)", emptySet(), null, loadImage = { ImageBitmap(20, 10) }) }
        compose.onNodeWithContentDescription("le port").assertExists()
        compose.onNodeWithText("le port").assertDoesNotExist()
    }

    // ------------------------------------------------------------ Widget (NOT-09)

    @Test fun widgetLinesKeepTheirPlaceInTheNote() {
        val body = "# Courses\n\n## Frais\n- [ ] **lait**\n  - [x] demi-écrémé\n- œufs\n---\n| a | b |\n|---|---|\n| 1 | 2 |"
        val lines = widgetLines(body, "Courses")
        assertEquals(listOf("Frais", "lait", "demi-écrémé", "• œufs", "a · b", "1 · 2"), lines.map { it.text })
        assertEquals(listOf(null, false, true, null, null, null), lines.map { it.checked })
        assertEquals(listOf(2, 3, 4, 5, 7, 9), lines.map { it.line })
        // Chaque ligne garde son texte exact, vérifié au moment de cocher.
        lines.forEach { assertEquals(body.split('\n')[it.line], it.raw) }
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    private fun widget(n: Note?, live: Boolean = false): android.view.View = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        GlanceRemoteViews().compose(context, DpSize(300.dp, 300.dp)) { GlanceTheme { NoteContent(n, live, Intent()) } }.remoteViews.apply(context, FrameLayout(context))
    }

    private fun all(v: android.view.View): List<android.view.View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }.orEmpty())
    private fun texts(v: android.view.View) = all(v).mapNotNull { (it as? TextView)?.text?.toString()?.ifEmpty { null } }
    private fun labels(v: android.view.View) = all(v).mapNotNull { it.contentDescription?.toString()?.ifEmpty { null } }

    @Test fun widgetSaysWhenTheNoteIsGone() =
        assertEquals(listOf("Cette note n'existe plus. Touchez pour en choisir une autre."), texts(widget(null)))

    @Test fun widgetButtonFollowsTheLiveState() {
        val followed = note("Courses").copy(followed = true)
        assertTrue("Lancer le suivi en direct" in labels(widget(followed)))
        assertTrue("Arrêter le suivi en direct" in labels(widget(followed, live = true)))
        // Le suivi tourne pour une autre note : le bouton propose d'y ajouter celle-ci.
        assertTrue("Lancer le suivi en direct" in labels(widget(note("Courses"), live = true)))
    }

    @Test fun choosingANote() {
        val chosen = mutableListOf<String>()
        compose.setContent { ChooseNote(listOf(note("Courses", content = "- [ ] lait"), note("Travaux", "Maison")), { chosen += it.path }) }
        compose.onNodeWithText("Maison").assertExists()
        compose.onNodeWithText("Courses").performClick()
        assertEquals(listOf("Notes/Courses.md"), chosen)
    }
}
