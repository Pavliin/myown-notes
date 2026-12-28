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
import org.junit.Rule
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
}
