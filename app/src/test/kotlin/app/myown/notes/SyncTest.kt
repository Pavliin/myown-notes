package app.myown.notes

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import app.myown.core.android.auth.AccountStore
import app.myown.notes.data.NotesDb
import app.myown.notes.data.NotesRepository
import app.myown.notes.data.NotesRepository.SyncState
import app.myown.notes.data.Pending
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Envoi, réception et fusion des notes, contre un faux Nextcloud. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class SyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val nc = FakeNextcloud()
    private lateinit var db: NotesDb
    private lateinit var repo: NotesRepository

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        nc.start()
        db = Room.inMemoryDatabaseBuilder(context, NotesDb::class.java).allowMainThreadQueries().build()
        repo = NotesRepository(context, db, AccountStore(context, "test"))
    }

    @After fun tearDown() { db.close(); nc.server.shutdown() }

    private suspend fun sync() = repo.sync(nc.client())
    private suspend fun note(path: String) = repo.dao.get(path)
    /** Une note déjà sur le serveur et sur le téléphone. */
    private suspend fun synced(content: String = "lait\npain\nœufs", name: String = "Courses"): String {
        nc.put("Notes/$name.md", content); sync(); nc.writes.clear()
        return "Notes/$name.md"
    }

    // ------------------------------------------------------------ Cas simples (NOT-02)

    @Test fun createdNoteIsSentOnce() = runBlocking {
        val n = repo.create("Courses", "lait")
        assertEquals(Pending.UPSERT, note(n.path)!!.pending)
        assertTrue(sync()); assertTrue(sync())
        assertEquals(listOf("PUT Notes/Courses.md"), nc.writes)
        assertEquals("lait", nc.text("Notes/Courses.md"))
        assertEquals(Pending.NONE, note(n.path)!!.pending)
    }

    @Test fun remoteNoteIsReceivedThenRemoved() = runBlocking {
        val p = synced("lait")
        assertEquals("lait", note(p)!!.content)
        nc.put(p, "lait\npain"); sync()
        assertEquals("lait\npain", note(p)!!.content)
        nc.files.clear(); sync()
        assertNull(note(p))
        assertTrue(nc.writes.isEmpty())
    }

    @Test fun editedNoteIsSent() = runBlocking {
        val p = synced()
        repo.saveContent(p, "lait")
        sync()
        assertEquals("lait", nc.text(p))
    }

    @Test fun renamedNoteIsMovedNotCopied() = runBlocking {
        val p = synced()
        val new = repo.rename(p, "Marché")
        assertEquals("Notes/Marché.md", new)
        sync()
        assertEquals(listOf("MOVE $p $new"), nc.writes)
        assertEquals(setOf(new), nc.files.keys)
        assertEquals(listOf(new), repo.dao.all().map { it.path })
    }

    @Test fun renamedAndEditedNote() = runBlocking {
        val p = synced()
        val new = repo.rename(p, "Marché")
        repo.saveContent(new, "lait"); sync()
        assertEquals("lait", nc.text(new)); assertNull(nc.text(p))
    }

    @Test fun deletedNoteIsRemovedFromServer() = runBlocking {
        val p = synced()
        repo.delete(p)
        assertEquals(1, nc.files.size)
        sync()
        assertTrue(nc.files.isEmpty()); assertNull(note(p))
    }

    @Test fun neverSentNoteLeavesNoTrace() = runBlocking {
        repo.delete(repo.create("Brouillon", "").path); sync()
        assertTrue(nc.writes.isEmpty())
    }

    // ------------------------------------------------------------ Conflits (NOT-02, NOT-03)

    @Test fun conflictingEditsAreMerged() = runBlocking {
        val p = synced("lait\npain\nœufs")
        repo.saveContent(p, "lait entier\npain\nœufs")
        nc.put(p, "lait\npain\nœufs\nbeurre")
        assertTrue(sync())
        assertEquals("lait entier\npain\nœufs\nbeurre", nc.text(p))
        assertEquals(nc.text(p), note(p)!!.content)
        assertEquals(Pending.NONE, note(p)!!.pending)
    }

    @Test fun textTypedDuringADownloadIsKept() = runBlocking {
        val p = synced("lait\npain\nœufs")
        nc.put(p, "lait\npain\nœufs\nbeurre")
        nc.onRead = { runBlocking { repo.saveContent(p, "lait entier\npain\nœufs") } }
        sync()
        nc.onRead = {}
        assertEquals("lait entier\npain\nœufs\nbeurre", note(p)!!.content)
        assertEquals(Pending.UPSERT, note(p)!!.pending)
        sync()
        assertEquals("lait entier\npain\nœufs\nbeurre", nc.text(p))
    }

    @Test fun noteDeletedElsewhereButEditedHereComesBack() = runBlocking {
        val p = synced()
        repo.saveContent(p, "toujours utile")
        nc.files.clear()
        assertTrue(sync())
        assertEquals("toujours utile", nc.text(p))
    }

    @Test fun newNoteNeverOverwritesOneWithTheSameName() = runBlocking {
        nc.put("Notes/Courses.md", "celle du serveur")
        repo.openOnScreen = "Notes/Courses.md"
        repo.create("Courses", "celle du téléphone")
        sync()
        assertEquals("celle du serveur", nc.text("Notes/Courses.md"))
        assertEquals("celle du téléphone", nc.text("Notes/Courses (2).md"))
        assertEquals(setOf("Courses", "Courses (2)"), repo.dao.all().map { it.title }.toSet())
        // L'écran ouvert suit la note.
        assertEquals("Notes/Courses (2).md", repo.openOnScreen)
    }

    @Test fun noteRenamedElsewhereKeepsItsFollowUp() = runBlocking {
        val p = synced()
        repo.setFollowed(p, true)
        nc.files["Notes/Marché.md"] = nc.files.remove(p)!!
        sync()
        val n = repo.dao.all().single()
        assertEquals("Notes/Marché.md", n.path); assertEquals("Marché", n.title)
        assertTrue(n.followed)
    }

    @Test fun textRefusedByAReadOnlyShareGoesToANewNote() = runBlocking {
        val p = synced("lait")
        repo.saveContent(p, "lait et beaucoup de texte")
        nc.refuse[p] = 403
        assertFalse(sync())
        assertEquals("lait", note(p)!!.content)
        assertEquals("lait et beaucoup de texte", note("Notes/Courses (2).md")!!.content)
    }

    // ------------------------------------------------------------ Favoris hors ligne (NOT-04)

    @Test fun favouriteChangedOfflineIsKeptThenSent() = runBlocking {
        val p = synced()
        repo.setFavorite(p, true)
        assertFalse(nc.files[p]!!.favorite)
        sync()
        assertTrue(nc.files[p]!!.favorite)
        assertTrue(note(p)!!.favorite); assertFalse(note(p)!!.favoritePending)
        // Et dans l'autre sens : le serveur redevient la référence.
        nc.files[p]!!.favorite = false; sync()
        assertFalse(note(p)!!.favorite)
    }

    @Test fun refusedFavouriteIsNotForgotten() = runBlocking {
        val p = synced()
        repo.setFavorite(p, true)
        nc.refuse[p] = 503
        assertFalse(sync())
        assertTrue(note(p)!!.favorite); assertTrue(note(p)!!.favoritePending)
        nc.refuse.clear(); sync()
        assertTrue(nc.files[p]!!.favorite)
    }

    /** Une base de la version publiée, avec une note modifiée et pas encore envoyée. */
    @Test fun upgradeKeepsNotes() = runBlocking {
        val name = "migration.db"
        val schema = org.json.JSONObject(java.io.File("schemas/app.myown.notes.data.NotesDb/1.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { v1 ->
            v1.execSQL(schema.getJSONArray("entities").getJSONObject(0).run { getString("createSql").replace("\${TABLE_NAME}", getString("tableName")) })
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) v1.execSQL(setup.getString(i))
            v1.execSQL("INSERT INTO notes VALUES ('Notes/A.md','A','','texte','ancien','\"1\"',5,1,1,NULL,0,NULL,1,0,1,NULL)")
            v1.version = 1
        }
        val v2 = Room.databaseBuilder(context, NotesDb::class.java, name).addMigrations(NotesDb.V1_V2).allowMainThreadQueries().build()
        val n = v2.dao().get("Notes/A.md")!!
        assertEquals("texte", n.content); assertEquals(Pending.UPSERT, n.pending)
        assertTrue(n.favorite); assertTrue(n.followed); assertFalse(n.favoritePending); assertNull(n.fileId)
        v2.close()
    }

    // ------------------------------------------------------------ Annulation (NOT-05)

    @Test fun undoneDeletionComesBackOnTheServer() = runBlocking {
        val p = synced()
        val before = repo.delete(p)!!
        sync()
        assertTrue(nc.files.isEmpty())
        repo.restore(before); assertTrue(sync())
        assertEquals(before.content, nc.text(p))
        assertEquals(Pending.NONE, note(p)!!.pending)
    }

    @Test fun deletionUndoneBeforeBeingSent() = runBlocking {
        val p = synced()
        repo.restore(repo.delete(p)!!); assertTrue(sync())
        assertEquals("lait\npain\nœufs", nc.text(p))
        assertEquals(1, repo.dao.all().size)
    }

    // ------------------------------------------------------------ Refus du serveur (NOT-06)

    @Test fun fullStorageIsReportedWithoutBlockingOthers() = runBlocking {
        val a = repo.create("A", "a").path; val b = repo.create("B", "b").path
        nc.refuse[a] = 507
        assertFalse(sync())
        val state = repo.state.value as SyncState.Failed
        assertTrue(state.unsent)
        assertEquals("L'espace de stockage du serveur est plein.", state.message)
        assertEquals("b", nc.text(b))
        assertEquals(Pending.UPSERT, note(a)!!.pending); assertEquals(Pending.NONE, note(b)!!.pending)
        nc.refuse.clear(); assertTrue(sync())
        assertEquals(SyncState.Idle, repo.state.value)
    }

    // ------------------------------------------------------------ Dossiers (NOT-12)

    @Test fun moveOfflineCreatesTheFolder() = runBlocking {
        val p = synced()
        val new = repo.move(p, " Maison / Cuisine ")
        assertEquals("Notes/Maison/Cuisine/Courses.md", new)
        assertEquals("Maison/Cuisine", note(new)!!.category)
        assertTrue(sync())
        assertEquals(setOf(new), nc.files.keys)
        assertEquals("Maison/Cuisine", repo.dao.all().single().category)
        // Retour hors de tout dossier.
        assertEquals(p, repo.move(new, "")); sync()
        assertEquals(setOf(p), nc.files.keys)
    }

    @Test fun moveNeverOverwrites() = runBlocking {
        val p = synced("la mienne")
        // Prise seulement sur le serveur : le téléphone ne le sait pas encore.
        nc.folders += "Notes/Maison"; nc.put("Notes/Maison/Courses.md", "une autre")
        repo.move(p, "Maison")
        assertTrue(sync()); assertTrue(sync())
        assertEquals("une autre", nc.text("Notes/Maison/Courses.md"))
        assertEquals("la mienne", nc.text("Notes/Maison/Courses (2).md"))
        // Prise sur le téléphone aussi.
        val q = synced("troisième")
        assertEquals("Notes/Maison/Courses (3).md", repo.move(q, "Maison"))
    }

    @Test fun moveBackBeforeSendingSendsNothing() = runBlocking {
        val p = synced()
        val new = repo.move(p, "Maison")
        assertEquals(p, repo.move(new, ""))
        assertNull(note(p)!!.renameFrom)
    }

    @Test fun renameToATakenNameGetsANumber() = runBlocking {
        val a = synced("a", "A"); synced("b", "B")
        assertEquals("Notes/B (2).md", repo.rename(a, "B"))
        assertEquals("Notes/B (2).md", repo.rename("Notes/B (2).md", "B"))
        assertEquals("b", note("Notes/B.md")!!.content)
    }

    @Test fun deletingARenamedNoteDeletesTheOldFile() = runBlocking {
        val p = synced()
        repo.delete(repo.rename(p, "Marché")); sync()
        assertTrue(nc.files.isEmpty()); assertTrue(repo.dao.all().isEmpty())
    }

    // ------------------------------------------------------------ Cases du widget (NOT-09, NOT-10)

    @Test fun boxTickedInTheWidgetIsSent() = runBlocking {
        val p = synced("---\ntags: [courses]\n---\n# Courses\n- [ ] lait\n- [ ] pain")
        // Les numéros de ligne du widget ignorent l'en-tête des étiquettes.
        assertTrue(repo.toggleTask(p, 1, "- [ ] lait"))
        sync()
        assertEquals("---\ntags: [courses]\n---\n# Courses\n- [x] lait\n- [ ] pain", nc.text(p))
        assertTrue(repo.toggleTask(p, 1, "- [x] lait"))
        assertTrue("- [ ] lait" in note(p)!!.content)
    }

    @Test fun onlyTheLineShownIsTicked() = runBlocking {
        val p = synced("- [ ] beurre\n- [ ] lait\n- [ ] sel\n- [ ] sel")
        // La note a changé depuis l'affichage : la ligne est retrouvée là où elle est.
        assertTrue(repo.toggleTask(p, 0, "- [ ] lait"))
        assertEquals("- [ ] beurre\n- [x] lait\n- [ ] sel\n- [ ] sel", note(p)!!.content)
        // Double appui, ligne disparue, ligne en double ailleurs : rien.
        assertFalse(repo.toggleTask(p, 1, "- [ ] lait"))
        assertFalse(repo.toggleTask(p, 0, "- [ ] farine"))
        assertFalse(repo.toggleTask(p, 0, "- [ ] sel"))
    }

    @Test fun readOnlyNoteCannotBeTicked() = runBlocking {
        val p = synced("- [ ] lait")
        repo.dao.upsert(note(p)!!.copy(canWrite = false))
        assertFalse(repo.toggleTask(p, 0, "- [ ] lait"))
    }

    @Test fun twoItemsTickedOnTwoPhonesStayTicked() = runBlocking {
        val p = synced("- [ ] lait\n- [ ] pain\n- [ ] sel")
        repo.toggleTask(p, 0, "- [ ] lait")
        nc.put(p, "- [ ] lait\n- [x] pain\n- [ ] sel")
        assertTrue(sync())
        assertEquals("- [x] lait\n- [x] pain\n- [ ] sel", nc.text(p))
        assertEquals(nc.text(p), note(p)!!.content)
    }
}
