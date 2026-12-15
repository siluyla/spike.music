package dev.lsm.spike.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lsm.spike.core.Session
import org.json.JSONArray
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerStoreInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = context.getSharedPreferences("servers", Context.MODE_PRIVATE)
    private val originalPreferences = preferences.all.toMap()
    private val originalConnection = Session.connection

    @Before
    fun isolatePreferences() {
        preferences.edit().clear().commit()
    }

    @After
    fun cleanPreferences() {
        preferences.edit().clear().apply {
            originalPreferences.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
        }.commit()
        Session.configureServer(
            originalConnection.base,
            originalConnection.password,
            originalConnection.timeoutMs
        )
    }

    @Test
    fun encryptedPasswordRoundTripsAndCorruptedCredentialIsNotTreatedAsBlank() {
        val encrypted = ServerStore.encrypt("server-password")
        val server = Server("test", "Test", "music.local", 3000, false, 10, encrypted)
        ServerStore.save(context, listOf(server))

        assertNull(ServerStore.activate(context, server.id))
        assertEquals("server-password", Session.password)

        ServerStore.save(context, listOf(server.copy(secret = "not-valid-ciphertext")))
        val error = ServerStore.activate(context, server.id)

        assertNotNull(error)
        assertTrue(error.orEmpty().contains("re-enter"))
        assertEquals("", Session.base)
    }

    @Test
    fun malformedPreferencesArePreservedAndValidEntriesSurviveAnInvalidEntry() {
        val valid = Server("good", "Local", "music.local", 3000, false, 10, "")
        val raw = JSONArray()
            .put(serverJson(valid))
            .put(serverJson(valid.copy(id = "bad", host = "bad host")))
            .toString()
        preferences.edit().putString("list", raw).commit()

        val loaded = ServerStore.load(context)
        assertEquals(listOf(valid), loaded.servers)
        assertNotNull(loaded.error)

        ServerStore.save(context, loaded.servers)
        val saved = JSONArray(preferences.getString("list", null))
        assertEquals(2, saved.length())
        assertEquals("bad host", saved.getJSONObject(0).getString("host"))

        val malformed = """[{"id":"unterminated"}"""
        preferences.edit().putString("list", malformed).commit()
        assertNotNull(ServerStore.load(context).error)
        assertEquals(malformed, preferences.getString("list", null))
    }

    private fun serverJson(server: Server) = org.json.JSONObject()
        .put("id", server.id)
        .put("name", server.name)
        .put("host", server.host)
        .put("port", server.port)
        .put("secure", server.secure)
        .put("timeout", server.timeoutSec)
        .put("secret", server.secret)
}
