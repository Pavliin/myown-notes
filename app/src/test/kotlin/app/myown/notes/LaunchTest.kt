package app.myown.notes

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ouvertures de l'appli : notification, raccourci (NOT-08), partage (NOT-07). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LaunchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun shared(subject: String?, text: String?) = Launch.of(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text))

    @Test fun sharedPageKeepsTitleAndLink() =
        assertEquals(Launch.Shared("Recette de crêpes", "https://exemple.org/crepes"), shared("Recette de\ncrêpes", "https://exemple.org/crepes"))

    @Test fun linkAloneIsNamedAfterTheSite() = assertEquals(Launch.Shared("exemple.org", "https://exemple.org/a/b"), shared(null, "https://exemple.org/a/b"))

    /** Sans objet, le titre viendra de la première ligne (NotesRepository.create). */
    @Test fun textAlone() = assertEquals(Launch.Shared("", "lait\npain"), shared(null, "lait\npain\n"))

    @Test fun emptyShareDoesNothing() = assertNull(shared(" ", ""))

    @Test fun shortcutAndNotification() {
        assertEquals(Launch.New, Launch.of(Intent(Launch.NEW_NOTE)))
        assertEquals(Launch.Open("Notes/À faire.md"), Launch.of(Launch.open(context, "Notes/À faire.md")))
        assertNull(Launch.of(Launch.open(context, null)))
    }
}
