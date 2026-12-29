package app.myown.notes

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import app.myown.core.dav.DavClient
import app.myown.core.dav.NcAccount
import app.myown.notes.data.NoteImages
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Images des notes : téléchargement, copie hors ligne, et mot de passe gardé pour le serveur du compte (NOT-17). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteImagesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val other = MockWebServer()
    private val png = java.io.ByteArrayOutputStream().also { Bitmap.createBitmap(3000, 100, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Before fun setUp() { server.start(); other.start() }
    @After fun tearDown() { runCatching { server.shutdown() }; other.shutdown() }

    private fun images() = DavClient(NcAccount(server.url("/").toString(), "u", "p"), "test").let { c -> NoteImages(context) { c } }
    private fun image() = MockResponse().setBody(Buffer().write(png)).setHeader("ETag", "\"1\"")

    @Test fun downloadedOnceThenReadOffline() = runBlocking {
        server.enqueue(image())
        val images = images()
        val b = images.load("Notes/a.md", ".attachments.1/x.png")!!
        // Réduite : 3000 pixels de large dépassent la limite.
        assertEquals(1500, b.width)
        assertEquals("/remote.php/dav/files/u/Notes/.attachments.1/x.png", server.takeRequest().path)
        assertNotNull(images.load("Notes/a.md", ".attachments.1/x.png"))
        assertEquals(1, server.requestCount)
        // Appli relancée sans réseau.
        server.shutdown()
        assertNotNull(images().load("Notes/a.md", ".attachments.1/x.png"))
        images().clear()
        assertNull(images().load("Notes/a.md", ".attachments.1/x.png"))
    }

    @Test fun missingOrUnreadableImage() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(images().load("Notes/a.md", "absente.png"))
        server.enqueue(MockResponse().setBody("<svg/>"))
        assertNull(images().load("Notes/a.md", "dessin.svg"))
    }

    @Test fun passwordNeverLeavesTheServer() = runBlocking {
        assertNull(images().load("Notes/a.md", other.url("/x.png").toString()))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/x.png")))
        assertNull(images().load("Notes/a.md", "x.png"))
        assertEquals(0, other.requestCount)
    }
}
