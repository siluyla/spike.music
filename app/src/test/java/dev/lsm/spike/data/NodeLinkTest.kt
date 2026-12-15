package dev.lsm.spike.data

import android.os.Looper
import dev.lsm.spike.core.ServerConnection
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NodeLinkTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        NodeLink.forget()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        NodeLink.forget()
        shadowOf(Looper.getMainLooper()).idle()
        server.shutdown()
    }

    @Test
    fun encodesSearchQueriesAndParsesTrackSearchPlaylistAndEmptyLoadTypes() = runBlocking {
        val connection = connection()
        val cases = listOf(
            """{"loadType":"track","data":${track("direct")}}""" to 1,
            """{"loadType":"search","data":[${track("search")}]}""" to 1,
            """{"loadType":"playlist","data":{"tracks":[${track("playlist")}]}}""" to 1,
            """{"loadType":"empty","data":[]}""" to 0
        )

        cases.forEachIndexed { index, (body, expectedCount) ->
            NodeLink.forget()
            enqueueReady(body)
            val result = NodeLink.search("artist & song", 10, connection)
            assertEquals(expectedCount, result.size)
            val info = server.takeRequest(2, TimeUnit.SECONDS)
            val capability = server.takeRequest(2, TimeUnit.SECONDS)
            val search = server.takeRequest(2, TimeUnit.SECONDS)
            assertEquals("/v4/info", info?.requestUrl?.encodedPath)
            assertEquals("/v4/loadstream", capability?.requestUrl?.encodedPath)
            assertEquals("ytsearch:artist & song", search?.requestUrl?.queryParameter("identifier"))
            if (index < 3) assertEquals("youtube:${listOf("direct", "search", "playlist")[index]}", result.single().id)
        }
    }

    @Test
    fun ignoresMalformedTrackEntriesAndRejectsUnknownLoadTypes() = runBlocking {
        val connection = connection()
        enqueueReady("""{"loadType":"search","data":[{"encoded":"missing-info"},{"info":{}},${track("valid")}]}""")
        assertEquals(1, NodeLink.search("q", 10, connection).size)

        listOf("unrecognized", "error").forEach { loadType ->
            NodeLink.forget()
            enqueueReady("""{"loadType":"$loadType","data":{"message":"bad response"}}""")
            val error = runCatching { NodeLink.search("q", 10, connection) }.exceptionOrNull()
            assertTrue(error is IOException)
            assertTrue(error?.message.orEmpty().contains(loadType))
        }
    }

    @Test
    fun rejectsServersThatDoNotIdentifyAsNodeLink() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"isNodelink":false}"""))

        val error = runCatching { NodeLink.search("q", 10, connection()) }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error?.message.orEmpty().contains("Only NodeLink servers"))
    }

    @Test
    fun reportsUnauthorizedNotFoundAndServerErrors() = runBlocking {
        val connection = connection()
        listOf(401 to "Wrong password", 403 to "Wrong password", 404 to "HTTP 404", 503 to "HTTP 503")
            .forEach { (status, message) ->
                NodeLink.forget()
                server.enqueue(MockResponse().setBody("""{"isNodelink":true}"""))
                server.enqueue(MockResponse().setBody(""))
                server.enqueue(MockResponse().setResponseCode(status))
                val error = runCatching { NodeLink.search("q", 1, connection) }.exceptionOrNull()
                assertTrue("Unexpected error for HTTP $status: $error", error is IOException)
                assertTrue(error?.message.orEmpty().contains(message))
            }
    }

    @Test
    fun cancellationCancelsTheUnderlyingOkHttpCall() = runBlocking {
        val connection = connection(timeoutMs = 20_000)
        server.enqueue(MockResponse().setBody("""{"isNodelink":true}"""))
        server.enqueue(MockResponse().setBody(""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val search = async(Dispatchers.IO) { NodeLink.search("slow", 10, connection) }
        repeat(3) { assertTrue(server.takeRequest(3, TimeUnit.SECONDS) != null) }
        val pendingCall = NodeLink.activeCallsSnapshot().single()

        search.cancelAndJoin()

        assertFalse(search.isActive)
        assertTrue(pendingCall.isCanceled())
    }

    @Test
    fun timeoutCancelsTheUnderlyingOkHttpCall() = runBlocking {
        val connection = connection(timeoutMs = 20_000)
        server.enqueue(MockResponse().setBody("""{"isNodelink":true}"""))
        server.enqueue(MockResponse().setBody(""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val search = async(Dispatchers.IO) {
            withTimeout(1_000) { NodeLink.search("slow", 10, connection) }
        }
        repeat(3) { assertTrue(server.takeRequest(3, TimeUnit.SECONDS) != null) }
        val pendingCall = NodeLink.activeCallsSnapshot().single()

        val error = runCatching { search.await() }.exceptionOrNull()

        assertTrue(error is TimeoutCancellationException)
        assertTrue(pendingCall.isCanceled())
        assertTrue(NodeLink.activeCallsSnapshot().isEmpty())
    }

    @Test
    fun forgettingConnectionCancelsSearchWithoutLoggingAnOrdinaryFailure() = runBlocking {
        val connection = connection(timeoutMs = 20_000)
        val failureLogsBefore = dev.lsm.spike.core.Session.snapshot()
            .count { it.contains("HTTP failed") }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val search = async(Dispatchers.IO) { NodeLink.search("slow", 10, connection) }
        assertTrue(server.takeRequest(3, TimeUnit.SECONDS) != null)
        val pendingCall = NodeLink.activeCallsSnapshot().single()

        NodeLink.forget()
        val error = runCatching { search.await() }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertTrue(pendingCall.isCanceled())
        assertTrue(NodeLink.activeCallsSnapshot().isEmpty())
        val failureLogsAfter = dev.lsm.spike.core.Session.snapshot()
            .count { it.contains("HTTP failed") }
        assertEquals(failureLogsBefore, failureLogsAfter)
    }

    @Test
    fun streamCacheSeparatesServersAndEvictsLeastRecentlyUsedEntry() = runBlocking {
        val firstConnection = connection(base = server.url("/one").toString().trimEnd('/'))
        val secondConnection = connection(base = server.url("/two").toString().trimEnd('/'))
        enqueueReady("""{"loadType":"search","data":[${track("same", uri = "https://example.test/same")}]}""")
        val firstTrack = NodeLink.search("same", 1, firstConnection).single()
        repeat(3) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }

        enqueueReady("""{"loadType":"search","data":[${track("same", uri = "https://example.test/same")}]}""")
        val secondTrack = NodeLink.search("same", 1, secondConnection).single()
        repeat(3) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }

        assertEquals(firstConnection.base, NodeLink.resolve("https://example.test/same", firstConnection).substringBefore("/v4/"))
        assertEquals(secondConnection.base, NodeLink.resolve("https://example.test/same", secondConnection).substringBefore("/v4/"))
        assertEquals(firstTrack.id, secondTrack.id)

        NodeLink.forget()
        val connection = connection()
        val tracks = (0..512).joinToString(",") { track("id-$it", uri = "https://example.test/$it") }
        enqueueReady("""{"loadType":"playlist","data":{"tracks":[$tracks]}}""")
        assertEquals(513, NodeLink.search("many", 600, connection).size)
        repeat(3) { assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null) }
        assertEquals(512, NodeLink.cachedStreamCount())

        server.enqueue(
            MockResponse().setBody("""{"loadType":"track","data":{"encoded":"resolved","info":{}}}""")
        )
        NodeLink.resolve("https://example.test/0", connection)
        assertEquals(
            "https://example.test/0",
            server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.queryParameter("identifier")
        )
    }

    @Test
    fun readTimeoutIsBoundedByServerTimeout() = runBlocking {
        val connection = connection(timeoutMs = 300)
        server.enqueue(MockResponse().setBody("""{"isNodelink":true}"""))
        server.enqueue(MockResponse().setBody(""))
        server.enqueue(MockResponse().setHeadersDelay(2, TimeUnit.SECONDS).setBody("{}"))

        val error = runCatching { NodeLink.search("slow", 1, connection) }.exceptionOrNull()

        assertTrue(
            "Expected a bounded socket timeout, got $error (${error?.javaClass?.name})",
            error is IOException &&
                (error is SocketTimeoutException || error.message.orEmpty().contains("timeout", true))
        )
    }

    private fun connection(
        base: String = server.url("/").toString().trimEnd('/'),
        timeoutMs: Int = 5_000
    ) = ServerConnection(base, "test-password", timeoutMs)

    private fun enqueueReady(loadTracks: String) {
        server.enqueue(MockResponse().setBody("""{"isNodelink":true}"""))
        server.enqueue(MockResponse().setBody(""))
        server.enqueue(MockResponse().setBody(loadTracks))
    }

    private fun track(id: String, uri: String = "https://example.test/$id") =
        """{"encoded":"encoded-$id","info":{"sourceName":"youtube","identifier":"$id","uri":"$uri","title":"$id","author":"artist","length":120000,"isStream":false}}"""
}
