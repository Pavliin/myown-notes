package app.myown.notes

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.myown.notes.ui.MainActivity

/** Ce que l'appli doit montrer à l'ouverture : depuis une notification, un raccourci ou un partage. */
sealed class Launch {
    data class Open(val path: String) : Launch()
    data object New : Launch()
    data class Shared(val title: String, val content: String) : Launch()

    companion object {
        const val NEW_NOTE = "app.myown.notes.action.NEW_NOTE"
        private const val EXTRA_NOTE = "note"

        /** [path] null : ouvre simplement l'appli. L'adresse rend l'intention unique, une par note. */
        fun open(context: Context, path: String?): Intent = Intent(context, MainActivity::class.java).apply {
            if (path != null) putExtra(EXTRA_NOTE, path).setData(Uri.fromParts("myown-note", path, null))
        }

        fun of(intent: Intent): Launch? = when (intent.action) {
            NEW_NOTE -> New
            Intent.ACTION_SEND -> shared(intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            else -> intent.getStringExtra(EXTRA_NOTE)?.let(::Open)
        }

        /** Titre : l'objet du partage (titre de la page), sinon la première ligne, ou le nom du site pour un lien seul. */
        internal fun shared(subject: String?, text: String?): Shared? {
            val content = text?.trim().orEmpty()
            val title = subject?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (content.isEmpty() && title.isEmpty()) return null
            val link = content.takeIf { it.matches(Regex("https?://\\S+")) }
            return Shared(title.ifEmpty { link?.let { Uri.parse(it).host }.orEmpty() }, content)
        }
    }
}
