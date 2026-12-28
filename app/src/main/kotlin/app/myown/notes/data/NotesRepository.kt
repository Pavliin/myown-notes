package app.myown.notes.data

import app.myown.core.android.util.tr
import app.myown.notes.R
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.myown.core.android.auth.AccountStore
import app.myown.core.android.auth.describe
import app.myown.core.android.util.Reminders
import app.myown.core.dav.DavClient
import app.myown.core.dav.DavException
import app.myown.core.nextcloud.FilesClient
import app.myown.core.nextcloud.OcsClient
import app.myown.core.nextcloud.Share
import app.myown.core.nextcloud.Sharee
import app.myown.core.text.FrontMatter
import app.myown.core.text.LineMerge
import app.myown.notes.NotesApp
import app.myown.notes.ui.Md
import app.myown.notes.widget.NoteWidget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

class NotesRepository(private val context: Context, db: NotesDb, private val store: AccountStore) {
    val dao = db.dao()
    private val mutex = Mutex()
    /** Tenu le temps de lire puis d'écrire une note : la saisie et la synchro ne s'écrasent jamais. */
    private val rows = Mutex()
    private val prefs = context.getSharedPreferences("notes_repo", Context.MODE_PRIVATE)

    sealed class SyncState {
        data object Idle : SyncState()
        data object Running : SyncState()
        /** [unsent] : des notes sont restées sur le téléphone parce que le serveur les a refusées. */
        data class Failed(val message: String, val unsent: Boolean = false) : SyncState()
    }

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state
    val notes = dao.observe()

    private val _moved = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 16)
    /** Ancien et nouveau chemin d'une note, pour ce qui la montre (écran ouvert). */
    val moved: SharedFlow<Pair<String, String>> = _moved

    /** Dossier des notes réglé dans l'appli Notes de Nextcloud (« Notes » par défaut). */
    var notesRoot: String
        get() = prefs.getString("root", null) ?: "Notes"
        private set(v) { prefs.edit().putString("root", v).apply() }

    init { ensureChannel() }

    // ------------------------------------------------------------ Modifications locales

    private suspend fun update(path: String, change: (Note) -> Note): Note? = rows.withLock {
        dao.get(path)?.let { n -> change(n).also { if (it != n) dao.upsert(it) } }
    }

    /** Chemin libre dans [dir] : « Titre », sinon « Titre (2) »… Rien n'est jamais remplacé. */
    private suspend fun freePath(dir: String, title: String, ext: String = ".md"): String {
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        val base = title.replace(Regex(" \\(\\d+\\)$"), "")
        return (sequenceOf(title) + generateSequence(2) { it + 1 }.map { "$base ($it)" }).map { "$prefix$it$ext" }.first { !dao.isUsed(it) }
    }

    /** [category] : dossier où ranger la note, déjà existant. */
    suspend fun create(title: String, content: String, category: String = ""): Note {
        val base = sanitize(title.ifBlank { firstLine(content).ifBlank { tr(R.string.new_note) } })
        val n = rows.withLock {
            val path = freePath(if (category.isEmpty()) notesRoot else "$notesRoot/$category", base)
            Note(path, titleOf(path), category, content, null, null, System.currentTimeMillis(), false, Pending.UPSERT).also { dao.upsert(it) }
        }
        requestSync()
        return n
    }

    suspend fun saveContent(path: String, content: String) {
        update(path) { n ->
            if (n.content == content || !n.canWrite) n
            else n.copy(content = content, modified = System.currentTimeMillis(), pending = Pending.UPSERT, seenContent = n.seenContent?.let { content })
        }
    }

    /**
     * Coche ou décoche une case depuis le widget. [raw] est la ligne montrée : si elle a bougé, elle est
     * retrouvée ; si elle a changé ou n'est plus unique, rien n'est coché à sa place. Vrai si la case a changé.
     */
    suspend fun toggleTask(path: String, line: Int, raw: String): Boolean {
        var done = false
        update(path) { n ->
            val content = n.content.replace("\r\n", "\n")
            val lines = content.split('\n')
            // Numéros de ligne du widget : ceux du texte, sans l'en-tête des étiquettes.
            val offset = lines.size - n.body.split('\n').size
            val at = (line + offset).takeIf { lines.getOrNull(it) == raw } ?: lines.indices.filter { it >= offset && lines[it] == raw }.singleOrNull()
            val new = at?.takeIf { n.canWrite && n.pending != Pending.DELETE }?.let { Md.toggleTask(content, it) }
            if (new == null || new == content) return@update n
            done = true
            n.copy(content = new, modified = System.currentTimeMillis(), pending = Pending.UPSERT, seenContent = n.seenContent?.let { new })
        }
        if (done) requestSync()
        return done
    }

    /** Renomme (déplace le fichier) ; renvoie le nouveau chemin. */
    suspend fun rename(path: String, title: String): String {
        val clean = sanitize(title)
        return relocate(path) { n -> if (clean.isEmpty() || clean == n.title) null else Triple(path.substringBeforeLast('/', ""), clean, n.category) }
    }

    /** Range la note dans le dossier [category] (« Maison/Cuisine »), créé au besoin, ou hors de tout dossier si vide. */
    suspend fun move(path: String, category: String): String {
        val clean = category.split('/').map { sanitize(it).trimStart('.') }.filter { it.isNotEmpty() }.take(MAX_DEPTH).joinToString("/")
        return relocate(path) { n -> if (clean == n.category) null else Triple(if (clean.isEmpty()) notesRoot else "$notesRoot/$clean", n.title, clean) }
    }

    /** [to] donne le dossier, le titre et la catégorie, ou null pour ne rien faire. Sans effet sur une note reçue en partage. */
    private suspend fun relocate(path: String, to: (Note) -> Triple<String, String, String>?): String {
        val new = rows.withLock {
            val n = dao.get(path)?.takeIf { !it.sharedWithMe } ?: return path
            val (dir, title, category) = to(n) ?: return path
            val origin = n.renameFrom ?: path
            dao.delete(path)
            // Retour au nom d'origine avant l'envoi : il n'y a plus rien à déplacer.
            val back = (if (dir.isEmpty()) "" else "$dir/") + title + extOf(path)
            val target = if (back == origin) back else freePath(dir, title, extOf(path))
            if (target == path) { dao.upsert(n); return path }
            dao.upsert(n.copy(path = target, title = titleOf(target), category = category, pending = Pending.UPSERT, renameFrom = origin.takeIf { it != target }))
            target
        }
        pathChanged(path, new)
        requestSync()
        return new
    }

    private suspend fun pathChanged(from: String, to: String) {
        if (openOnScreen == from) openOnScreen = to
        _moved.tryEmit(from to to)
        NoteWidget.follow(context, from, to)
    }

    suspend fun delete(path: String): Note? {
        val n = rows.withLock {
            dao.get(path)?.also { if (it.etag == null && it.renameFrom == null) dao.delete(path) else dao.upsert(it.copy(pending = Pending.DELETE)) }
        }
        requestSync()
        return n
    }

    /** Annule une suppression, même déjà envoyée au serveur : la note y est alors recréée. */
    suspend fun restore(n: Note) {
        rows.withLock {
            val now = dao.get(n.path)
            dao.upsert(
                if (now != null) n.copy(pending = Pending.UPSERT, etag = now.etag, baseContent = now.baseContent, renameFrom = now.renameFrom)
                else n.copy(pending = Pending.UPSERT, etag = null, baseContent = null, renameFrom = null, fileId = null, sharedOut = false, favoritePending = n.favorite),
            )
        }
        requestSync()
    }

    /** Le changement est gardé en attente : il part à la prochaine synchro, même fait hors ligne. */
    suspend fun setFavorite(path: String, fav: Boolean) {
        update(path) { it.copy(favorite = fav, favoritePending = true) }
        requestSync()
    }

    suspend fun setFollowed(path: String, followed: Boolean) {
        update(path) { it.copy(followed = followed, seenContent = it.seenContent ?: it.content) }
    }

    /** L'utilisateur a vu la version actuelle : plus de surlignage. */
    suspend fun markSeen(path: String) { update(path) { it.copy(seenContent = it.content) } }

    suspend fun clearLocal() { dao.clear(); prefs.edit().clear().apply() }

    // ------------------------------------------------------------ Partage (API OCS)

    private fun ocs() = store.client()?.let { OcsClient(it) }
    private fun files() = store.client()?.let { FilesClient(it) }

    suspend fun shares(path: String): List<Share> = ocs()?.sharesOf("/$path").orEmpty()
    suspend fun searchSharees(q: String): List<Sharee> = if (q.length < 2) emptyList() else ocs()?.searchSharees(q).orEmpty()

    suspend fun share(path: String, sharee: Sharee, permissions: Int): Share? {
        flushOne(path)
        val s = ocs()?.createShare("/$path", sharee.shareType, sharee.shareWith, permissions)
        update(path) { it.copy(sharedOut = true) }
        return s
    }

    suspend fun updateShare(id: String, permissions: Int) { ocs()?.updateShare(id, permissions) }

    suspend fun unshare(path: String, id: String) {
        ocs()?.deleteShare(id)
        val left = runCatching { shares(path) }.getOrNull()
        if (left != null && left.isEmpty()) update(path) { it.copy(sharedOut = false) }
    }

    /** Une note doit exister sur le serveur avant d'être partagée. */
    private suspend fun flushOne(path: String) {
        if (dao.get(path)?.pending == Pending.NONE) return
        sync()
        if (dao.get(path)?.pending != Pending.NONE) throw IllegalStateException(tr(R.string.the_note_is_not_saved_on_the_server_yet))
    }

    // ------------------------------------------------------------ Synchronisation

    fun requestSync() = app.myown.core.android.util.SyncNow.request(context, NotesSyncWorker::class.java, 20)

    fun schedulePeriodic() {
        val req = PeriodicWorkRequestBuilder<NotesSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    suspend fun sync(): Boolean = store.client()?.let { sync(it) } ?: false

    internal suspend fun sync(dav: DavClient): Boolean = mutex.withLock {
        val files = FilesClient(dav)
        val ocs = OcsClient(dav)
        _state.value = SyncState.Running
        try {
            if (!prefs.contains("root")) notesRoot = ocs.notesPath()
            val refused = push(files)
            pull(files, ocs)
            _state.value = if (refused == null) SyncState.Idle else SyncState.Failed(if (refused.code == 507) tr(R.string.server_storage_full) else describe(refused), unsent = true)
            return refused == null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _state.value = SyncState.Failed(describe(e))
            if (e is DavException && e.code == 401) throw e
            return false
        }
    }

    /** Envoie ce qui attend. Une note refusée n'arrête pas les autres : le premier refus est renvoyé à la fin. */
    private suspend fun push(files: FilesClient): DavException? {
        var refused: DavException? = null
        suspend fun attempt(action: suspend () -> Unit) {
            try { action() } catch (e: DavException) { if (e.code == 401) throw e; refused = refused ?: e }
        }
        for (n in dao.pending()) attempt { if (n.pending == Pending.DELETE) pushDelete(files, n) else pushContent(files, n) }
        for (n in dao.pendingFavorites()) attempt {
            try { files.setFavorite(n.path, n.favorite) } catch (e: DavException) { if (e.code != 404) throw e }
            // Changé encore pendant l'envoi : reste en attente.
            update(n.path) { if (it.favorite == n.favorite) it.copy(favoritePending = false) else it }
        }
        return refused
    }

    private suspend fun pushDelete(files: FilesClient, n: Note) {
        // Renommage jamais envoyé : le fichier porte encore l'ancien nom, et le nouveau est peut-être à une autre note.
        if (n.renameFrom != null) files.delete(n.renameFrom, null)
        else try { files.delete(n.path, n.etag) } catch (e: DavException) { if (e.code == 412) files.delete(n.path, null) else throw e }
        rows.withLock { if (dao.get(n.path)?.pending == Pending.DELETE) dao.delete(n.path) }
    }

    private suspend fun pushContent(files: FilesClient, n: Note) {
        val folder = n.path.substringBeforeLast('/', "")
        var etag = n.etag
        if (n.renameFrom != null) {
            if (folder.isNotEmpty()) files.mkdirs(folder)
            try {
                files.move(n.renameFrom, n.path)
                // Jamais relue depuis son envoi : la version du serveur est la nôtre.
                if (etag == null) etag = files.stat(n.path)?.etag
            } catch (e: DavException) {
                when (e.code) {
                    404 -> etag = null // jamais envoyée, ou supprimée ailleurs
                    412 -> { nextName(n)?.let { pushContent(files, it) }; return }
                    else -> throw e
                }
            }
            update(n.path) { it.copy(renameFrom = null, etag = etag) }
            if (etag != null && n.content == n.baseContent) {
                update(n.path) { if (it.content == n.content) it.copy(pending = Pending.NONE) else it }
                return
            }
        }
        suspend fun recreate(): String? { if (folder.isNotEmpty()) files.mkdirs(folder); return files.write(n.path, n.content, null) }
        val (final, newEtag) = try {
            n.content to if (etag == null) recreate() else files.write(n.path, n.content, etag)
        } catch (e: DavException) {
            when (e.code) {
                412 -> {
                    val (remote, remoteEtag) = try { files.read(n.path) } catch (e2: DavException) { if (e2.code == 404) null to null else throw e2 }
                    when {
                        // Supprimée ailleurs mais modifiée ici : elle revient.
                        remote == null -> n.content to recreate()
                        remote == n.content -> remote to remoteEtag
                        // Note neuve dont le nom est déjà pris sur le serveur : elle en prend un autre.
                        etag == null -> { nextName(n)?.let { pushContent(files, it) }; return }
                        // Modifiée ailleurs : fusion ligne à ligne avec la dernière version connue.
                        else -> LineMerge.merge(n.baseContent ?: "", n.content, remote).text.let { it to files.write(n.path, it, remoteEtag) }
                    }
                }
                404, 409 -> n.content to recreate()
                403 -> { becameReadOnly(n); throw e }
                else -> throw e
            }
        }
        val tag = newEtag ?: files.stat(n.path)?.etag
        rows.withLock {
            val cur = dao.get(n.path) ?: return@withLock
            if (cur.pending == Pending.DELETE) dao.upsert(cur.copy(etag = tag, baseContent = final))
            else if (cur.content == n.content) {
                dao.upsert(cur.copy(content = final, baseContent = final, etag = tag, pending = Pending.NONE, renameFrom = null,
                    seenContent = cur.seenContent?.let { if (it == n.content) final else it }))
            } else {
                // La personne a continué d'écrire pendant l'envoi.
                val again = if (final == n.content) cur.content else LineMerge.merge(n.content, cur.content, final).text
                dao.upsert(cur.copy(content = again, baseContent = final, etag = tag, renameFrom = null, pending = Pending.UPSERT))
            }
        }
    }

    /** Le nom est pris par une autre note sur le serveur : on passe au suivant, sans toucher à cette autre note. */
    private suspend fun nextName(n: Note): Note? {
        val new = rows.withLock {
            val cur = dao.get(n.path) ?: return null
            val path = freePath(n.path.substringBeforeLast('/', ""), cur.title, extOf(n.path))
            dao.delete(n.path)
            cur.copy(path = path, title = titleOf(path)).also { dao.upsert(it) }
        }
        pathChanged(n.path, new.path)
        return new
    }

    /** Le partage est passé en lecture seule : le texte saisi ici est gardé dans une nouvelle note. */
    private suspend fun becameReadOnly(n: Note) {
        update(n.path) { it.copy(pending = Pending.NONE, canWrite = false, content = n.baseContent ?: n.content) }
        if (n.baseContent != null && n.baseContent != n.content) create(n.title, n.content)
    }

    /** Enregistre la version du serveur, fusionnée avec ce qui a été saisi depuis. */
    private suspend fun receive(path: String, remote: String, etag: String?, meta: (Note) -> Note): Note? = update(path) { cur ->
        if (cur.pending == Pending.NONE) meta(cur.copy(content = remote, baseContent = remote, etag = etag))
        else if (cur.pending == Pending.DELETE) cur
        else {
            val merged = LineMerge.merge(cur.baseContent ?: "", cur.content, remote).text
            meta(cur.copy(content = merged, baseContent = remote, etag = etag, pending = if (merged == remote && cur.renameFrom == null) Pending.NONE else Pending.UPSERT))
        }
    }

    private suspend fun pull(files: FilesClient, ocs: OcsClient) {
        val root = notesRoot
        val remote = mutableListOf<Pair<app.myown.core.nextcloud.RemoteFile, String>>() // fichier, catégorie
        suspend fun walk(dir: String, cat: String, depth: Int) {
            for (f in files.list(dir)) {
                if (f.path.trim('/') == dir.trim('/')) continue
                if (f.isDirectory) { if (!f.name.startsWith(".") && depth < MAX_DEPTH) walk(f.path, if (cat.isEmpty()) f.name else "$cat/${f.name}", depth + 1) }
                else if (isNote(f.name)) remote += f to cat
            }
        }
        walk(root, "", 0)
        val sharedResult = runCatching { ocs.sharedWithMe() }
        val shared = sharedResult.getOrDefault(emptyList())
        val sharedInfo = HashMap<String, Share>()
        for (s in shared) {
            val target = s.fileTarget.trim('/')
            if (target.startsWith("$root/")) { sharedInfo[target] = s; continue }
            if (s.itemType == "file" && isNote(target)) {
                files.stat(target)?.let { remote += it to ""; sharedInfo[target] = s }
            } else if (s.itemType == "folder") {
                files.list(target).filter { !it.isDirectory && isNote(it.name) }.forEach { remote += it to target.substringAfterLast('/'); sharedInfo[it.path.trim('/')] = s }
            }
        }
        // Dossier partagé rangé par le destinataire dans son dossier Notes : ses notes en héritent.
        val folderShares = sharedInfo.filterValues { it.itemType == "folder" }
        val sharedOut = runCatching { ocs.sharedByMe() }.getOrNull()?.map { it.path.trim('/') }?.toSet()

        val seen = HashSet<String>()
        val remotePaths = remote.mapTo(HashSet()) { (f, _) -> f.path.trim('/') }
        for ((f, cat) in remote) {
            val path = f.path.trim('/')
            if (!seen.add(path)) continue
            val share = sharedInfo[path] ?: folderShares.entries.firstOrNull { path.startsWith(it.key + "/") }?.value
            val local = dao.get(path) ?: f.fileId?.let { renamedElsewhere(it, path, cat, remotePaths) }
            val out = sharedOut?.let { path in it || it.any { p -> path.startsWith("$p/") } } ?: local?.sharedOut ?: false
            val meta = { n: Note -> n.copy(sharedWithMe = share != null, owner = share?.ownerDisplayName, canWrite = share?.canEdit ?: f.canWrite, sharedOut = out,
                fileId = f.fileId ?: n.fileId, favorite = if (n.favoritePending) n.favorite else f.favorite) }
            if (local == null) {
                // Renommée ici pendant cette synchro : le serveur montre encore l'ancien nom.
                if (dao.isUsed(path)) continue
                val (content, etag) = files.read(path)
                rows.withLock {
                    if (!dao.isUsed(path)) dao.upsert(meta(Note(path, titleOf(path), cat, content, content, etag ?: f.etag, f.lastModified, f.favorite, Pending.NONE,
                        seenContent = if (share != null) null else content)))
                }
                continue
            }
            if (local.pending != Pending.NONE) continue
            if (local.etag != f.etag) {
                val (content, etag) = files.read(path)
                // La note a pu être modifiée ici pendant le téléchargement : [receive] la relit et fusionne.
                val updated = receive(path, content, etag ?: f.etag) { meta(it).copy(modified = f.lastModified, category = cat) } ?: continue
                if (local.followed && content != local.content && path != openOnScreen) notifyChange(updated, local.content)
            } else update(path) { if (it.pending == Pending.NONE) meta(it) else it }
        }
        // Sans la liste des partages (erreur passagère), on ne supprime pas les notes partagées avec moi.
        for (n in dao.all()) if (n.pending == Pending.NONE && n.path !in seen && (sharedResult.isSuccess || !n.sharedWithMe)) dao.deleteIfSent(n.path)
    }

    /** Une note renommée ou déplacée depuis un autre appareil garde son suivi et ce qui attend d'être envoyé. */
    private suspend fun renamedElsewhere(fileId: Long, path: String, category: String, remotePaths: Set<String>): Note? {
        var from = ""
        val new = rows.withLock {
            val n = dao.byFileId(fileId)?.takeIf { it.path !in remotePaths && it.renameFrom == null } ?: return null
            from = n.path
            dao.delete(n.path)
            n.copy(path = path, title = titleOf(path), category = category).also { dao.upsert(it) }
        }
        pathChanged(from, path)
        return new
    }

    /** Relit une note si elle a changé sur le serveur (note ouverte, notes suivies). */
    suspend fun refresh(path: String, notify: Boolean): Boolean = mutex.withLock {
        val files = files() ?: return false
        val n = dao.get(path) ?: return false
        val f = runCatching { files.stat(path) }.getOrNull() ?: return false
        if (f.etag == n.etag) return false
        val (remote, etag) = files.read(path)
        val cur = dao.get(path) ?: return false
        val new = receive(path, remote, etag ?: f.etag) { if (it.pending == Pending.NONE) it.copy(modified = f.lastModified) else it } ?: return false
        if (new.pending == Pending.UPSERT) requestSync()
        if (notify && cur.followed && remote != cur.content && path != openOnScreen) notifyChange(cur.copy(content = remote), cur.content)
        true
    }

    /** Note affichée au premier plan : ses changements se voient à l'écran, pas besoin de notifier. */
    @Volatile var openOnScreen: String? = null

    suspend fun refreshFollowed() { for (n in dao.followed()) runCatching { refresh(n.path, notify = true) } }

    private fun notifyChange(n: Note, before: String) {
        val added = LineMerge.changedLines(before, n.content).size
        // Une ligne modifiée (case cochée…) apparaît comme retirée puis ajoutée : on ne compte que les vrais retraits.
        val removed = (LineMerge.removedCount(before, n.content) - added).coerceAtLeast(0)
        val parts = buildList {
            if (added > 0) add(if (added == 1) tr(R.string.n1_line_added_or_changed) else tr(R.string.x_lines_added_or_changed, added))
            if (removed > 0) add(if (removed == 1) tr(R.string.n1_removed) else tr(R.string.x_removed, removed))
        }
        Reminders.show(context, "note:" + n.path, tr(R.string.x_changed, n.title), parts.joinToString(", ").ifEmpty { tr(R.string.new_version) } + (n.owner?.let { tr(R.string.note_by_x, it) } ?: ""),
            n.path, FOLLOW_CHANNEL)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(FOLLOW_CHANNEL, tr(R.string.followed_notes), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = tr(R.string.a_followed_note_was_changed_by_someone_e)
            })
        }
    }

    companion object {
        const val FOLLOW_CHANNEL = "followed_notes"
        /** Profondeur de dossiers lue dans le dossier des notes. */
        private const val MAX_DEPTH = 4
        private fun titleOf(path: String) = path.substringAfterLast('/').substringBeforeLast('.')
        private fun extOf(path: String) = if (path.endsWith(".txt", true)) ".txt" else ".md"
        fun isNote(name: String) = name.endsWith(".md", true) || name.endsWith(".txt", true)
        fun sanitize(t: String) = t.trim().replace(Regex("[/\\\\:*?\"<>|\\n\\r\\t]"), "-").take(100).trim('.', ' ')
        fun firstLine(content: String) = FrontMatter.body(content).lineSequence()
            .map { it.trim().trimStart('#', '-', '*', '>', ' ').removePrefix("[ ] ").removePrefix("[x] ").trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(60)
    }
}

class NotesSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as NotesApp
        return try { if (app.repository.sync()) Result.success() else Result.retry() } catch (e: DavException) { Result.failure() }
    }
}
