package app.myown.notes

import app.myown.core.dav.DavClient
import app.myown.core.dav.NcAccount
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** Faux Nextcloud en mémoire : fichiers, dossiers, versions (ETag), favoris, et refus comme le vrai. */
class FakeNextcloud : Dispatcher() {
    class File(var content: String, var version: Int, val id: Long, var favorite: Boolean = false, var permissions: String = "RGDNVW")

    val server = MockWebServer().also { it.dispatcher = this }
    /** Chemin relatif aux fichiers de l'utilisateur : « Notes/Courses.md ». */
    val files = sortedMapOf<String, File>()
    val folders = mutableSetOf("Notes")
    val writes = mutableListOf<String>()
    /** Réponse forcée pour une écriture (chemin vers code HTTP). */
    val refuse = mutableMapOf<String, Int>()
    /** Appelé pendant un téléchargement, avant la réponse. */
    var onRead: (String) -> Unit = {}
    private var next = 0

    fun start() = server.start()
    fun client() = DavClient(NcAccount(server.url("/").toString(), "u", "p"), "test")
    fun put(path: String, content: String) {
        val f = files[path]
        if (f == null) files[path] = File(content, ++next, 100L + next) else { f.content = content; f.version = ++next }
    }
    fun text(path: String) = files[path]?.content

    private fun code(c: Int) = MockResponse().setResponseCode(c)
    private fun etag(f: File) = "\"v${f.version}\""
    private fun entry(path: String): String {
        val href = "/remote.php/dav/files/u/" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val f = files[path]
        val props = if (f == null) "<d:resourcetype><d:collection/></d:resourcetype><d:getetag>\"d\"</d:getetag>"
        else "<d:resourcetype/><d:getetag>${etag(f)}</d:getetag><oc:fileid>${f.id}</oc:fileid><oc:permissions>${f.permissions}</oc:permissions><oc:favorite>${if (f.favorite) 1 else 0}</oc:favorite>"
        return "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    }

    @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl!!
        if ("remote.php" !in url.pathSegments) {
            return if (url.encodedPath.contains("/apps/notes/")) MockResponse().setBody("""{"notesPath":"Notes"}""")
            else MockResponse().setBody("""{"ocs":{"meta":{"status":"ok"},"data":[]}}""")
        }
        val path = url.pathSegments.drop(4).filter { it.isNotEmpty() }.joinToString("/")
        val f = files[path]
        val parent = path.substringBeforeLast('/', "")
        val match = request.getHeader("If-Match")
        if (request.method in setOf("PUT", "MOVE", "DELETE", "PROPPATCH")) refuse[path]?.let { return code(it) }
        return when (request.method) {
            "PROPFIND" -> when {
                f == null && path !in folders -> code(404)
                else -> {
                    val inside = if (f == null && request.getHeader("Depth") == "1") (files.keys + folders).filter { it.substringBeforeLast('/', "") == path && it != path } else emptyList()
                    code(207).setHeader("Content-Type", "application/xml")
                        .setBody((listOf(path) + inside).joinToString("", """<d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">""", "</d:multistatus>") { entry(it) })
                }
            }
            "GET" -> { onRead(path); files[path]?.let { MockResponse().setBody(it.content).setHeader("ETag", etag(it)) } ?: code(404) }
            "PUT" -> when {
                match != null && (f == null || match != etag(f)) -> code(412)
                request.getHeader("If-None-Match") == "*" && f != null -> code(412)
                parent.isNotEmpty() && parent !in folders -> code(409)
                else -> { put(path, request.body.readUtf8()); writes += "PUT $path"; code(if (f == null) 201 else 204).setHeader("ETag", etag(files[path]!!)) }
            }
            "DELETE" -> when {
                f == null -> code(404)
                match != null && match != etag(f) -> code(412)
                else -> { files.remove(path); writes += "DELETE $path"; code(204) }
            }
            "MOVE" -> {
                val to = server.url("/").resolve(request.getHeader("Destination")!!)!!.pathSegments.drop(4).joinToString("/")
                when {
                    f == null -> code(404)
                    files[to] != null && request.getHeader("Overwrite") == "F" -> code(412)
                    to.substringBeforeLast('/', "") !in folders -> code(409)
                    else -> { files.remove(path); files[to] = f; writes += "MOVE $path $to"; code(201) }
                }
            }
            "MKCOL" -> if (folders.add(path)) code(201) else code(405)
            "PROPPATCH" -> { f!!.favorite = "<oc:favorite>1" in request.body.readUtf8(); writes += "FAV $path"; code(207).setBody("""<d:multistatus xmlns:d="DAV:"/>""") }
            else -> code(405)
        }
    }
}
