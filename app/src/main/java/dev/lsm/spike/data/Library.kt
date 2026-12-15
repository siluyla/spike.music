package dev.lsm.spike.data

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** Keyed on source identity, never on a server, so the library survives server switches. */
@Entity
data class Song(
    @PrimaryKey val id: String, val title: String, val artist: String,
    val artworkUrl: String?, val uri: String, val likedAt: Long? = null
)
@Entity(indices = [Index("songId")])
data class Play(val songId: String, val playedAt: Long, @PrimaryKey(autoGenerate = true) val n: Long = 0)
@Entity
data class Playlist(val name: String, @PrimaryKey(autoGenerate = true) val id: Long = 0)
@Entity(indices = [Index("playlistId")])
data class Entry(val playlistId: Long, val songId: String, val position: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0)
data class Item(@Embedded val song: Song, val n: Long, val position: Long)

@Dao
interface LibraryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(song: Song)
    @Query("UPDATE Song SET likedAt = :at WHERE id = :id") suspend fun setLiked(id: String, at: Long?)
    @Query("SELECT COUNT(*) FROM Song WHERE id = :id AND likedAt IS NOT NULL") fun isLiked(id: String): Flow<Int>
    @Query("SELECT * FROM Song WHERE likedAt IS NOT NULL ORDER BY likedAt DESC") fun liked(): Flow<List<Song>>
    @Query("SELECT Song.* FROM Song JOIN Play ON Play.songId = Song.id GROUP BY Song.id ORDER BY MAX(Play.playedAt) DESC LIMIT 100")
    fun recent(): Flow<List<Song>>
    @Query("SELECT Song.* FROM Song JOIN Play ON Play.songId = Song.id GROUP BY Song.id HAVING COUNT(*) > 1 ORDER BY COUNT(*) DESC LIMIT 20")
    fun mostPlayed(): Flow<List<Song>>
    @Insert suspend fun log(play: Play)
    @Query("DELETE FROM Play") suspend fun clearHistory()
    @Query("SELECT * FROM Playlist ORDER BY name") fun playlists(): Flow<List<Playlist>>
    @Insert suspend fun create(playlist: Playlist): Long
    @Update suspend fun rename(playlist: Playlist)
    @Delete suspend fun delete(playlist: Playlist)
    @Query("DELETE FROM Entry WHERE playlistId = :id") suspend fun clear(id: Long)
    @Query("SELECT Song.*, Entry.n, Entry.position FROM Entry JOIN Song ON Song.id = Entry.songId WHERE playlistId = :id ORDER BY position, Entry.n")
    fun items(id: Long): Flow<List<Item>>
    @Insert suspend fun insert(entry: Entry)
    @Query("DELETE FROM Entry WHERE n = :n") suspend fun remove(n: Long)
    @Query("UPDATE Entry SET position = :position WHERE n = :n") suspend fun move(n: Long, position: Long)
}

@Database(entities = [Song::class, Play::class, Playlist::class, Entry::class], version = 1, exportSchema = false)
abstract class LibraryDb : RoomDatabase() {
    abstract fun dao(): LibraryDao
}

object Library {
    @Volatile private var db: LibraryDb? = null
    @Volatile private var testDb: LibraryDb? = null

    fun dao(c: Context): LibraryDao = (testDb ?: db ?: synchronized(this) {
        testDb ?: db ?: Room.databaseBuilder(c.applicationContext, LibraryDb::class.java, "library.db")
            .build().also { db = it }
    }).dao()

    internal fun setTestDatabase(database: LibraryDb?) {
        testDb = database
    }
}

fun MediaItem.toSong(): Song? {
    val uri = (requestMetadata.mediaUri ?: localConfiguration?.uri)?.toString() ?: return null
    if (!uri.startsWith("lsm:") || mediaId.isEmpty()) return null
    return Song(mediaId, mediaMetadata.title?.toString() ?: "", mediaMetadata.artist?.toString() ?: "",
        mediaMetadata.artworkUri?.toString(), uri)
}

fun Song.toMediaItem(): MediaItem = MediaItem.Builder().setMediaId(id).setUri(Uri.parse(uri))
    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
        .setArtworkUri(artworkUrl?.let(Uri::parse)).build())
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(uri)).build())
    .build()
