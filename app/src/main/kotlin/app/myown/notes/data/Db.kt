package app.myown.notes.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import app.myown.core.text.FrontMatter
import kotlinx.coroutines.flow.Flow

object Pending { const val NONE = 0; const val UPSERT = 1; const val DELETE = 2 }

/**
 * Une note = un fichier Markdown dans les fichiers Nextcloud de l'utilisateur.
 * [path] est relatif à la racine de ses fichiers (`Notes/Courses.md`, ou `Courses.md` pour une
 * note partagée avec lui, à l'endroit où Nextcloud l'a placée).
 */
@Entity(tableName = "notes")
data class Note(
    @PrimaryKey val path: String,
    val title: String,
    /** Sous-dossier dans le dossier des notes (catégorie de l'appli Notes web), "" à la racine. */
    val category: String,
    val content: String,
    /** Dernier contenu connu du serveur : base des fusions à trois. */
    val baseContent: String?,
    val etag: String?,
    val modified: Long,
    val favorite: Boolean,
    val pending: Int,
    /** Ancien chemin à déplacer sur le serveur (renommage hors ligne). */
    val renameFrom: String? = null,
    val sharedWithMe: Boolean = false,
    val owner: String? = null,
    val canWrite: Boolean = true,
    /** Je l'ai partagée avec quelqu'un. */
    val sharedOut: Boolean = false,
    /** « Suivre cette note » : notification à chaque changement venu d'ailleurs. */
    val followed: Boolean = false,
    /** Contenu au dernier passage de l'utilisateur, pour surligner ce qui a changé depuis. */
    val seenContent: String? = null,
    /** Identifiant du fichier sur le serveur : retrouve une note renommée ou déplacée ailleurs. */
    val fileId: Long? = null,
    /** Favori changé ici et pas encore envoyé. */
    @ColumnInfo(defaultValue = "0") val favoritePending: Boolean = false,
) {
    val tags: List<String> get() = FrontMatter.tags(content)
    val body: String get() = FrontMatter.body(content)
    val unseen: Boolean get() = seenContent != null && seenContent != content
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE pending != 2 ORDER BY favorite DESC, modified DESC")
    fun observe(): Flow<List<Note>>

    @Query("SELECT * FROM notes WHERE path = :path")
    fun observeOne(path: String): Flow<Note?>

    @Query("SELECT * FROM notes WHERE path = :path")
    suspend fun get(path: String): Note?

    @Query("SELECT * FROM notes")
    suspend fun all(): List<Note>

    @Query("SELECT * FROM notes WHERE pending != 0")
    suspend fun pending(): List<Note>

    @Query("SELECT * FROM notes WHERE followed = 1 AND pending != 2")
    suspend fun followed(): List<Note>

    @Query("SELECT * FROM notes WHERE favoritePending = 1 AND pending = 0")
    suspend fun pendingFavorites(): List<Note>

    @Query("SELECT * FROM notes WHERE fileId = :id AND pending != 2 LIMIT 1")
    suspend fun byFileId(id: Long): Note?

    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE path = :path OR renameFrom = :path)")
    suspend fun isUsed(path: String): Boolean

    @Upsert suspend fun upsert(n: Note)

    /** Retire une note disparue du serveur, sauf si elle vient d'être modifiée ici. */
    @Query("DELETE FROM notes WHERE path = :path AND pending = 0")
    suspend fun deleteIfSent(path: String)

    @Query("DELETE FROM notes WHERE path = :path")
    suspend fun delete(path: String)

    @Query("DELETE FROM notes") suspend fun clear()
}

@Database(entities = [Note::class], version = 2, exportSchema = true)
abstract class NotesDb : RoomDatabase() {
    abstract fun dao(): NoteDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, NotesDb::class.java, "notes.db").addMigrations(V1_V2).build()

        /** Favoris en attente et identifiant du fichier. Les notes sont gardées. */
        val V1_V2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN fileId INTEGER")
                db.execSQL("ALTER TABLE notes ADD COLUMN favoritePending INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
