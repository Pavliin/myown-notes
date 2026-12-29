package app.myown.notes

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.myown.notes.data.Note
import app.myown.notes.data.Pending
import app.myown.notes.ui.FolderDialog
import app.myown.notes.ui.NoteCard
import app.myown.notes.ui.folders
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
}
