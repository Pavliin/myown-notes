package app.myown.notes.data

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
import app.myown.core.dav.DavException
import app.myown.core.nextcloud.FilesClient
import app.myown.core.nextcloud.OcsClient
import app.myown.core.nextcloud.Share
import app.myown.core.nextcloud.Sharee
import app.myown.core.text.FrontMatter
import app.myown.core.text.LineMerge
import app.myown.notes.NotesApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

class NotesRepository(private val context: Context, db: NotesDb, private val store: AccountStore) {
    val dao = db.dao()
    private val mutex = Mutex()
    private val prefs = context.getSharedPreferences("notes_repo", Context.MODE_PRIVATE)

    sealed class SyncState {
        data object Idle : SyncState()
        data object Running : SyncState()
        data class Failed(val message: String) : SyncState()
    }

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state
    val notes = dao.observe()

    /** Dossier des notes réglé dans l'appli Notes de Nextcloud (« Notes » par défaut). */
    var notesRoot: String
        get() = prefs.getString("root", null) ?: "Notes"
        private set(v) { prefs.edit().putString("root", v).apply() }

    init { ensureChannel() }

    // ------------------------------------------------------------ Modifications locales

    suspend fun create(title: String, content: String): Note {
        val base = sanitize(title.ifBlank { firstLine(content).ifBlank { "Nouvelle note" } })
        var path = "$notesRoot/$base.md"
        var i = 2
        while (dao.get(path) != null) { path = "$notesRoot/$base ($i).md"; i++ }
        val n = Note(path, path.substringAfterLast('/').removeSuffix(".md"), "", content, null, null, System.currentTimeMillis(), false, Pending.UPSERT)
        dao.upsert(n)
        requestSync()
        return n
    }

    suspend fun saveContent(path: String, content: String) {
        val n = dao.get(path) ?: return
        if (n.content == content || !n.canWrite) return
        dao.upsert(n.copy(content = content, modified = System.currentTimeMillis(), pending = Pending.UPSERT, seenContent = n.seenContent?.let { content }))
    }

    /** Renomme (déplace le fichier) ; renvoie le nouveau chemin. */
    suspend fun rename(path: String, title: String): String {
        val n = dao.get(path) ?: return path
        val clean = sanitize(title)
        if (clean.isEmpty() || clean == n.title || n.sharedWithMe) return path
        val ext = if (path.endsWith(".txt")) ".txt" else ".md"
        val dir = path.substringBeforeLast('/', "")
        val newPath = (if (dir.isEmpty()) "" else "$dir/") + clean + ext
        if (dao.get(newPath) != null) return path
        dao.delete(path)
        dao.upsert(n.copy(path = newPath, title = clean, pending = Pending.UPSERT, renameFrom = n.renameFrom ?: if (n.etag != null) path else null))
        requestSync()
        return newPath
    }

    suspend fun delete(path: String): Note? {
        val n = dao.get(path) ?: return null
        if (n.etag == null && n.renameFrom == null) dao.delete(path) else dao.upsert(n.copy(pending = Pending.DELETE))
        requestSync()
        return n
    }

    suspend fun restore(n: Note) { dao.upsert(n.copy(pending = Pending.UPSERT)); requestSync() }

    suspend fun setFavorite(path: String, fav: Boolean) {
        val n = dao.get(path) ?: return
        dao.upsert(n.copy(favorite = fav))
        runCatching { files()?.setFavorite(path, fav) }
    }

    suspend fun setFollowed(path: String, followed: Boolean) {
        val n = dao.get(path) ?: return
        dao.upsert(n.copy(followed = followed, seenContent = n.seenContent ?: n.content))
    }

    /** L'utilisateur a vu la version actuelle : plus de surlignage. */
    suspend fun markSeen(path: String) {
        val n = dao.get(path) ?: return
        if (n.seenContent != n.content) dao.upsert(n.copy(seenContent = n.content))
    }

    suspend fun clearLocal() { dao.clear(); prefs.edit().clear().apply() }

    // ------------------------------------------------------------ Partage (API OCS)

    private fun ocs() = store.client()?.let { OcsClient(it) }
    private fun files() = store.client()?.let { FilesClient(it) }

    suspend fun shares(path: String): List<Share> = ocs()?.sharesOf("/$path").orEmpty()
    suspend fun searchSharees(q: String): List<Sharee> = if (q.length < 2) emptyList() else ocs()?.searchSharees(q).orEmpty()

    suspend fun share(path: String, sharee: Sharee, permissions: Int): Share? {
        flushOne(path)
        val s = ocs()?.createShare("/$path", sharee.shareType, sharee.shareWith, permissions)
        dao.get(path)?.let { dao.upsert(it.copy(sharedOut = true)) }
        return s
    }

    suspend fun updateShare(id: String, permissions: Int) { ocs()?.updateShare(id, permissions) }

    suspend fun unshare(path: String, id: String) {
        ocs()?.deleteShare(id)
        val left = runCatching { shares(path) }.getOrNull()
        if (left != null && left.isEmpty()) dao.get(path)?.let { dao.upsert(it.copy(sharedOut = false)) }
    }

    /** Une note doit exister sur le serveur avant d'être partagée. */
    private suspend fun flushOne(path: String) {
        if (dao.get(path)?.pending == Pending.NONE) return
        sync()
        if (dao.get(path)?.pending != Pending.NONE) throw IllegalStateException("La note n'est pas encore enregistrée sur le serveur.")
    }

    // ------------------------------------------------------------ Synchronisation

    fun requestSync() {
        val req = OneTimeWorkRequestBuilder<NotesSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun schedulePeriodic() {
        val req = PeriodicWorkRequestBuilder<NotesSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    suspend fun sync(): Boolean = mutex.withLock {
        val dav = store.client() ?: return false
        val files = FilesClient(dav)
        val ocs = OcsClient(dav)
        _state.value = SyncState.Running
        try {
            if (!prefs.contains("root")) notesRoot = ocs.notesPath()
            push(files)
            pull(files, ocs)
            _state.value = SyncState.Idle
            return true
        } catch (e: Exception) {
            _state.value = SyncState.Failed(describe(e))
            if (e is DavException && e.code == 401) throw e
            return false
        }
    }

    private suspend fun push(files: FilesClient) {
        for (n in dao.pending()) {
            try {
                if (n.pending == Pending.DELETE) {
                    n.renameFrom?.let { runCatching { files.delete(it, null) } }
                    try { files.delete(n.path, n.etag) } catch (e: DavException) { if (e.code == 412) files.delete(n.path, null) else if (e.code != 404) throw e }
                    dao.delete(n.path)
                    continue
                }
                var etag = n.etag
                n.renameFrom?.let { from ->
                    try { files.move(from, n.path) } catch (e: DavException) { if (e.code == 404) etag = null else throw e }
                }
                if (etag == null) n.path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { files.mkdirs(it) }
                val (final, newEtag) = try {
                    n.content to files.write(n.path, n.content, etag)
                } catch (e: DavException) {
                    when (e.code) {
                        // Modifiée ailleurs : fusion ligne à ligne avec la dernière version connue.
                        412 -> {
                            val (remote, remoteEtag) = files.read(n.path)
                            val merged = LineMerge.merge(n.baseContent ?: "", n.content, remote).text
                            merged to files.write(n.path, merged, remoteEtag)
                        }
                        404 -> n.content to files.write(n.path, n.content, null)
                        403 -> { dao.upsert(n.copy(pending = Pending.NONE, canWrite = false, content = n.baseContent ?: n.content)); continue }
                        else -> throw e
                    }
                }
                val tag = newEtag ?: files.stat(n.path)?.etag
                val cur = dao.get(n.path) ?: continue
                if (cur.content == n.content) {
                    dao.upsert(cur.copy(content = final, baseContent = final, etag = tag, pending = Pending.NONE, renameFrom = null,
                        seenContent = cur.seenContent?.let { if (it == n.content) final else it }))
                } else {
                    // L'utilisateur a continué d'écrire pendant l'envoi.
                    val again = if (final == n.content) cur.content else LineMerge.merge(n.content, cur.content, final).text
                    dao.upsert(cur.copy(content = again, baseContent = final, etag = tag, renameFrom = null, pending = Pending.UPSERT))
                }
            } catch (e: DavException) {
                if (e.code == 401) throw e
            }
        }
    }

    private suspend fun pull(files: FilesClient, ocs: OcsClient) {
        val root = notesRoot
        val remote = mutableListOf<Pair<app.myown.core.nextcloud.RemoteFile, String>>() // fichier, catégorie
        suspend fun walk(dir: String, cat: String, depth: Int) {
            for (f in files.list(dir)) {
                if (f.path.trim('/') == dir.trim('/')) continue
                if (f.isDirectory) { if (!f.name.startsWith(".") && depth < 4) walk(f.path, if (cat.isEmpty()) f.name else "$cat/${f.name}", depth + 1) }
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
        for ((f, cat) in remote) {
            val path = f.path.trim('/')
            if (!seen.add(path)) continue
            val share = sharedInfo[path] ?: folderShares.entries.firstOrNull { path.startsWith(it.key + "/") }?.value
            val local = dao.get(path)
            val out = sharedOut?.let { path in it || it.any { p -> path.startsWith("$p/") } } ?: local?.sharedOut ?: false
            val meta = { n: Note -> n.copy(sharedWithMe = share != null, owner = share?.ownerDisplayName, canWrite = share?.canEdit ?: f.canWrite, sharedOut = out, favorite = f.favorite) }
            if (local == null) {
                val (content, etag) = files.read(path)
                dao.upsert(meta(Note(path, f.name.substringBeforeLast('.'), cat, content, content, etag ?: f.etag, f.lastModified, f.favorite, Pending.NONE,
                    seenContent = if (share != null) null else content)))
                continue
            }
            if (local.pending != Pending.NONE) continue
            if (local.etag != f.etag) {
                val (content, etag) = files.read(path)
                val updated = meta(local.copy(content = content, baseContent = content, etag = etag ?: f.etag, modified = f.lastModified, category = cat))
                dao.upsert(updated)
                if (local.followed && content != local.content) notifyChange(updated, local.content)
            } else {
                val m = meta(local)
                if (m != local) dao.upsert(m)
            }
        }
        // Sans la liste des partages (erreur passagère), on ne supprime pas les notes partagées avec moi.
        for (n in dao.all()) if (n.pending == Pending.NONE && n.path !in seen && (sharedResult.isSuccess || !n.sharedWithMe)) dao.delete(n.path)
    }

    /** Relit une note si elle a changé sur le serveur (note ouverte, notes suivies). */
    suspend fun refresh(path: String, notify: Boolean): Boolean = mutex.withLock {
        val files = files() ?: return false
        val n = dao.get(path) ?: return false
        val f = runCatching { files.stat(path) }.getOrNull() ?: return false
        if (f.etag == n.etag) return false
        val (remote, etag) = files.read(path)
        val cur = dao.get(path) ?: return false
        if (cur.pending == Pending.UPSERT) {
            val merged = LineMerge.merge(cur.baseContent ?: "", cur.content, remote).text
            dao.upsert(cur.copy(content = merged, baseContent = remote, etag = etag ?: f.etag, pending = if (merged == remote) Pending.NONE else Pending.UPSERT))
            if (merged != remote) requestSync()
        } else {
            dao.upsert(cur.copy(content = remote, baseContent = remote, etag = etag ?: f.etag, modified = f.lastModified))
        }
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
            if (added > 0) add(if (added == 1) "1 ligne ajoutée ou modifiée" else "$added lignes ajoutées ou modifiées")
            if (removed > 0) add(if (removed == 1) "1 retirée" else "$removed retirées")
        }
        Reminders.show(context, "note:" + n.path, "« ${n.title} » a changé", parts.joinToString(", ").ifEmpty { "Nouvelle version" } + (n.owner?.let { " · note de $it" } ?: ""),
            n.path, FOLLOW_CHANNEL)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(FOLLOW_CHANNEL, "Notes suivies", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Une note suivie a été modifiée par quelqu'un d'autre"
            })
        }
    }

    companion object {
        const val FOLLOW_CHANNEL = "followed_notes"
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
