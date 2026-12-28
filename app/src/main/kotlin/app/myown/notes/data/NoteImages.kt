package app.myown.notes.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.myown.core.dav.DavClient
import app.myown.core.nextcloud.FilesClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Images rangées dans Nextcloud et citées par une note. Seuls les fichiers de la personne sont lus :
 * une adresse vers un autre site n'est jamais appelée. Une image déjà vue reste lisible hors ligne.
 */
class NoteImages(context: Context, private val client: () -> DavClient?) {
    private val dir = File(context.noBackupFilesDir, "images")
    private val mutex = Mutex()
    /** Déjà vérifiées auprès du serveur depuis l'ouverture de l'appli. */
    private val fresh = HashSet<String>()

    /** L'image citée par [src] dans la note [notePath], ou null si elle est absente ou illisible. */
    suspend fun load(notePath: String, src: String): Bitmap? {
        val path = resolve(notePath, src) ?: return null
        return withContext(Dispatchers.IO) { mutex.withLock { file(path) }?.let(::decode) }
    }

    fun clear() { dir.deleteRecursively(); fresh.clear() }

    private fun file(path: String): File? {
        val name = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        val image = File(dir, name)
        val tag = File(dir, "$name.etag")
        if (path !in fresh) try {
            client()?.let { if (download(it, path, image, tag)) fresh += path }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // Hors ligne : la copie gardée suffit.
        }
        return image.takeIf { it.exists() }?.also { it.setLastModified(System.currentTimeMillis()) }
    }

    /** Vrai si le serveur a répondu : à jour, téléchargée ou absente. */
    private fun download(dav: DavClient, path: String, image: File, tag: File): Boolean {
        val req = Request.Builder().url(FilesClient(dav).url(path))
        if (image.exists() && tag.exists()) req.header("If-None-Match", tag.readText())
        // Sans redirection : le mot de passe d'appli ne part qu'au serveur du compte.
        dav.http.newBuilder().followRedirects(false).build().newCall(req.build()).execute().use { r ->
            if (r.code == 304) return true
            if (r.code == 404) { image.delete(); tag.delete(); return true }
            val body = r.body
            if (!r.isSuccessful || body == null || body.contentLength() > MAX_FILE) return false
            dir.mkdirs()
            val tmp = File(dir, image.name + ".tmp")
            tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
            if (tmp.length() > MAX_FILE || !tmp.renameTo(image)) { tmp.delete(); return false }
            r.header("ETag")?.let(tag::writeText) ?: tag.delete()
        }
        trim()
        return true
    }

    /** Garde les images vues le plus récemment. */
    private fun trim() {
        var total = 0L
        dir.listFiles().orEmpty().filter { !it.name.contains('.') }.sortedByDescending { it.lastModified() }.forEach {
            total += it.length()
            if (total > MAX_TOTAL) { File(dir, it.name + ".etag").delete(); it.delete() }
        }
    }

    /** Une photo de téléphone est réduite à la taille d'un écran, pour ne pas saturer la mémoire. */
    private fun decode(f: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        o.inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(o.outWidth, o.outHeight) / it <= MAX_SIDE }
        o.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(f.path, o)
    }

    companion object {
        private const val MAX_FILE = 25L * 1024 * 1024
        private const val MAX_TOTAL = 150L * 1024 * 1024
        private const val MAX_SIDE = 2048

        /** Chemin, dans les fichiers de la personne, de l'image [src] citée par [notePath]. Null pour tout ce qui sort de là. */
        internal fun resolve(notePath: String, src: String): String? {
            if (Regex("^([a-zA-Z][a-zA-Z0-9+.-]*:|//)").containsMatchIn(src)) return null
            val clean = src.substringBefore('#').substringBefore('?')
            val decoded = runCatching { URLDecoder.decode(clean.replace("+", "%2B"), "UTF-8") }.getOrDefault(clean)
            val parts = ArrayDeque<String>()
            if (!decoded.startsWith("/")) parts += notePath.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }
            for (p in decoded.split('/')) when (p) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull() ?: return null
                else -> parts += p
            }
            return parts.joinToString("/").ifEmpty { null }
        }
    }
}
