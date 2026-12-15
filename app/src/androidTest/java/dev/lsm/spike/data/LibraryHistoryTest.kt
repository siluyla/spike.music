package dev.lsm.spike.data

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lsm.spike.ui.screens.LibraryScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryHistoryTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dao by lazy { Library.dao(context) }
    private var testDatabase: LibraryDb? = null
    private var playlistId: Long? = null
    private var songId: String? = null

    @Before
    fun setUp() {
        testDatabase = Room.inMemoryDatabaseBuilder(context, LibraryDb::class.java)
            .allowMainThreadQueries()
            .build()
        Library.setTestDatabase(testDatabase)
    }

    @Test
    fun confirmingClearsHistoryAndCancelPreservesItWithoutTouchingLikesOrPlaylists() = runBlocking {
        val song = Song(
            id = UUID.randomUUID().toString(),
            title = "History test track",
            artist = "Test artist",
            artworkUrl = null,
            uri = "lsm://test"
        )
        songId = song.id
        dao.add(song)
        dao.setLiked(song.id, System.currentTimeMillis())
        dao.log(Play(song.id, System.currentTimeMillis()))
        dao.log(Play(song.id, System.currentTimeMillis() + 1))
        playlistId = dao.create(Playlist("History test ${UUID.randomUUID()}"))
        dao.insert(Entry(playlistId!!, song.id, 100))
        dao.insert(Entry(playlistId!!, song.id, 100))

        assertEquals(1, dao.recent().first().size)
        assertEquals(1, dao.mostPlayed().first().size)
        val items = dao.items(playlistId!!).first()
        assertEquals(2, items.size)
        assertEquals(items.sortedBy { it.n }.map { it.n }, items.map { it.n })

        composeRule.setContent {
            MaterialTheme { LibraryScreen(player = null) }
        }
        composeRule.onNodeWithText("Clear listening history").performClick()
        composeRule.onNodeWithText("Clear listening history?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dao.recent().first().size)

        composeRule.onNodeWithText("Clear listening history").performClick()
        composeRule.onNodeWithText("Clear history").performClick()
        composeRule.waitUntil(5_000) {
            runBlocking { dao.recent().first().isEmpty() && dao.mostPlayed().first().isEmpty() }
        }

        assertEquals(song.id, dao.liked().first().single().id)
        assertTrue(dao.items(playlistId!!).first().all { it.song.id == song.id })
        composeRule.onNodeWithText("Recently played").assertIsDisplayed()
        composeRule.onNodeWithText("0 songs").assertIsDisplayed()
    }

    @After
    fun cleanDatabase() = runBlocking {
        if (testDatabase != null) {
            composeRule.setContent { }
            dao.clearHistory()
            playlistId?.let { id ->
                dao.clear(id)
                dao.delete(Playlist("unused", id))
            }
            songId?.let { dao.setLiked(it, null) }
        }
        Library.setTestDatabase(null)
        testDatabase?.close()
        testDatabase = null
    }
}
