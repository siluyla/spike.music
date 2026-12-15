package dev.lsm.spike.data

import android.net.Uri
import android.os.SystemClock
import dev.lsm.spike.core.ServerConnection
import dev.lsm.spike.core.Session
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Track(
    val title: String, val source: String, val streamUrl: String,
    val artist: String, val durationMs: Long, val artworkUrl: String?, val id: String
)

/** HTTP requests share one client and are cancelled with their owning coroutine. */
object NodeLink {
    private const val MAX_CACHED_STREAMS = 512
    private const val REQUEST_TIMEOUT_MS = 45_000L
    private val streams = LinkedHashMap<String, String>(MAX_CACHED_STREAMS, 0.75f, true)
    private val callLock = Any()
    private val activeCalls = java.util.concurrent.ConcurrentHashMap.newKeySet<Call>()
    private val activeContinuations =
        java.util.concurrent.ConcurrentHashMap<Call, CancellableContinuation<HttpResult>>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var readyBase = ""
    @Volatile private var readyAt = 0L
    @Volatile private var networkGeneration = 0L

    private data class HttpResult(val code: Int, val body: String)

    private fun generationSnapshot(): Long = synchronized(callLock) { networkGeneration }

    private fun requireCurrentGeneration(generation: Long) {
        if (generation != networkGeneration) {
            throw CancellationException("NodeLink connection changed")
        }
    }

    private fun registerCall(
        call: Call,
        generation: Long,
        continuation: CancellableContinuation<HttpResult>? = null
    ): Boolean = synchronized(callLock) {
        if (generation != networkGeneration) return@synchronized false
        activeCalls.add(call)
        if (continuation != null) activeContinuations[call] = continuation
        true
    }

    private fun unregisterCall(call: Call) {
        synchronized(callLock) {
            activeCalls.remove(call)
            activeContinuations.remove(call)
        }
    }

    private fun consumeInitialBytes(response: Response) {
        response.body?.byteStream()?.use { stream ->
            val buffer = ByteArray(4096)
            var read = 0
            while (read < buffer.size) {
                val count = stream.read(buffer, read, buffer.size - read)
                if (count <= 0) break
                read += count
            }
        }
    }

    private fun call(path: String, connection: ServerConnection, range: String? = null): Call {
        val request = Request.Builder()
            .url(connection.base + path)
            .header("Authorization", connection.password)
            .apply { if (range != null) header("Range", range) }
            .build()
        val boundedClient = client.newBuilder()
            .connectTimeout(connection.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(connection.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(connection.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()
        return boundedClient.newCall(request)
    }

    private fun requestBlocking(
        path: String,
        connection: ServerConnection,
        generation: Long,
        range: String? = null,
        allowedCodes: Set<Int> = setOf(200),
        readBody: Boolean = true
    ): HttpResult {
        val started = SystemClock.elapsedRealtime()
        val request = call(path, connection, range)
        if (!registerCall(request, generation)) {
            throw CancellationException("NodeLink connection changed")
        }
        try {
            request.execute().use { response ->
                val code = response.code
                if (code == 401 || code == 403) throw IOException("Wrong password")
                if (code !in allowedCodes) {
                    throw IOException("HTTP $code from ${path.substringBefore('?')}")
                }
                val body = if (readBody) response.body?.string().orEmpty() else {
                    consumeInitialBytes(response)
                    ""
                }
                Session.add("HTTP $code ${path.substringBefore('?')} (${SystemClock.elapsedRealtime() - started}ms)")
                return HttpResult(code, body)
            }
        } catch (error: Exception) {
            if (error !is CancellationException) {
                Session.add("HTTP failed ${path.substringBefore('?')}: ${error.message ?: error.javaClass.simpleName}")
            }
            throw error
        } finally {
            unregisterCall(request)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun request(
        path: String,
        connection: ServerConnection,
        generation: Long,
        range: String? = null,
        allowedCodes: Set<Int> = setOf(200),
        readBody: Boolean = true
    ): HttpResult = suspendCancellableCoroutine { continuation ->
        val started = SystemClock.elapsedRealtime()
        val request = call(path, connection, range)
        if (!registerCall(request, generation, continuation)) {
            continuation.cancel(CancellationException("NodeLink connection changed"))
            return@suspendCancellableCoroutine
        }
        continuation.invokeOnCancellation {
            request.cancel()
            unregisterCall(request)
        }
        request.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                unregisterCall(call)
                if (continuation.isActive) {
                    Session.add("HTTP failed ${path.substringBefore('?')}: ${e.message ?: e.javaClass.simpleName}")
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val code = it.code
                        if (code == 401 || code == 403) throw IOException("Wrong password")
                        if (code !in allowedCodes) {
                            throw IOException("HTTP $code from ${path.substringBefore('?')}")
                        }
                        val body = if (readBody) it.body?.string().orEmpty() else {
                            consumeInitialBytes(it)
                            ""
                        }
                        val result = HttpResult(code, body)
                        Session.add(
                            "HTTP $code ${path.substringBefore('?')} " +
                                "(${SystemClock.elapsedRealtime() - started}ms)"
                        )
                        if (continuation.isActive) continuation.resume(result)
                    }
                } catch (error: Exception) {
                    if (continuation.isActive) {
                        if (error is IOException) {
                            Session.add(
                                "HTTP failed ${path.substringBefore('?')}: " +
                                    (error.message ?: error.javaClass.simpleName)
                            )
                        }
                        continuation.resumeWithException(error)
                    }
                } finally {
                    unregisterCall(call)
                }
            }
        })
    }

    private suspend fun get(path: String, connection: ServerConnection, generation: Long): JSONObject {
        val response = request(path, connection, generation)
        requireCurrentGeneration(generation)
        return JSONObject(response.body)
    }

    private fun getBlocking(path: String, connection: ServerConnection, generation: Long): JSONObject {
        val response = requestBlocking(path, connection, generation)
        requireCurrentGeneration(generation)
        return JSONObject(response.body)
    }

    private suspend fun nodeLinkInfo(connection: ServerConnection, generation: Long): JSONObject {
        val info = get("/v4/info", connection, generation)
        check(info.optBoolean("isNodelink")) { "Only NodeLink servers are supported." }
        return info
    }

    private suspend fun hasLoadStream(connection: ServerConnection, generation: Long): Boolean {
        val response = request(
            "/v4/loadstream", connection, generation, allowedCodes = setOf(200, 404)
        )
        requireCurrentGeneration(generation)
        return response.code != 404
    }

    private fun nodeLinkInfoBlocking(connection: ServerConnection, generation: Long): JSONObject {
        val info = getBlocking("/v4/info", connection, generation)
        check(info.optBoolean("isNodelink")) { "Only NodeLink servers are supported." }
        return info
    }

    private suspend fun ensureReady(connection: ServerConnection, generation: Long) {
        requireCurrentGeneration(generation)
        val now = SystemClock.elapsedRealtime()
        if (connection.base.isNotEmpty() && connection.base == readyBase && now - readyAt < 5 * 60_000) {
            return
        }
        nodeLinkInfo(connection, generation)
        check(hasLoadStream(connection, generation)) {
            "Enable /v4/loadstream on the NodeLink server."
        }
        requireCurrentGeneration(generation)
        readyBase = connection.base
        readyAt = SystemClock.elapsedRealtime()
    }

    private fun ensureReadyBlocking(connection: ServerConnection, generation: Long) {
        requireCurrentGeneration(generation)
        val now = SystemClock.elapsedRealtime()
        if (connection.base.isNotEmpty() && connection.base == readyBase && now - readyAt < 5 * 60_000) {
            return
        }
        nodeLinkInfoBlocking(connection, generation)
        val response = requestBlocking(
            "/v4/loadstream", connection, generation, allowedCodes = setOf(200, 404)
        )
        check(response.code != 404) { "Enable /v4/loadstream on the NodeLink server." }
        requireCurrentGeneration(generation)
        readyBase = connection.base
        readyAt = SystemClock.elapsedRealtime()
    }

    private fun streamUrl(encoded: String, connection: ServerConnection) =
        "${connection.base}/v4/loadstream?format=passthrough&encodedTrack=${enc(encoded)}"

    private fun streamKey(connection: ServerConnection, reference: String) =
        "${connection.base}|$reference"

    @Synchronized
    private fun cachedStream(key: String): String? = streams[key]

    @Synchronized
    private fun cacheStream(key: String, streamUrl: String) {
        streams[key] = streamUrl
        while (streams.size > MAX_CACHED_STREAMS) {
            val oldest = streams.entries.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    /** Turns a server-independent track reference into a stream on the active server. */
    fun resolve(ref: String): String = resolve(ref, Session.connection)

    fun resolve(ref: String, connection: ServerConnection): String {
        val generation = generationSnapshot()
        val key = streamKey(connection, ref)
        cachedStream(key)?.let {
            requireCurrentGeneration(generation)
            return it
        }
        ensureReadyBlocking(connection, generation)
        val started = SystemClock.elapsedRealtime()
        val result = getBlocking("/v4/loadtracks?identifier=${enc(ref)}", connection, generation)
        val track = parseResolvedTrack(result)
        Session.add("Resolved track (${SystemClock.elapsedRealtime() - started}ms)")
        val resolved = streamUrl(track, connection)
        requireCurrentGeneration(generation)
        cachedStream(key)?.let { return it }
        cacheStream(key, resolved)
        return resolved
    }

    private suspend fun resolveSuspending(
        ref: String,
        connection: ServerConnection,
        generation: Long
    ): String {
        val key = streamKey(connection, ref)
        cachedStream(key)?.let {
            requireCurrentGeneration(generation)
            return it
        }
        ensureReady(connection, generation)
        val result = get("/v4/loadtracks?identifier=${enc(ref)}", connection, generation)
        val resolved = streamUrl(parseResolvedTrack(result), connection)
        requireCurrentGeneration(generation)
        cachedStream(key)?.let { return it }
        cacheStream(key, resolved)
        return resolved
    }

    private fun parseResolvedTrack(result: JSONObject): String {
        val data = when (result.optString("loadType")) {
            "track" -> result.optJSONObject("data")
            "search" -> result.optJSONArray("data")?.optJSONObject(0)
            else -> null
        } ?: throw IOException("Track not available on this server")
        return data.optString("encoded").takeIf { it.isNotBlank() && it != "null" }
            ?: throw IOException("Malformed NodeLink track response")
    }

    private fun enc(value: String) = java.net.URLEncoder.encode(value, "UTF-8")

    /** End to end: server info, a search, then the first bytes of real audio. */
    suspend fun test(): String = test(Session.connection)

    internal suspend fun test(connection: ServerConnection): String = withTimeout(REQUEST_TIMEOUT_MS) {
        val generation = generationSnapshot()
        Session.add("Testing server ${connection.base}")
        val info = nodeLinkInfo(connection, generation)
        val version = info.optJSONObject("version")?.optString("semver")
        val track = search("test", 1, connection, generation).firstOrNull()
            ?: error("NodeLink $version: no playable result")
        val reference = Uri.parse(track.streamUrl).getQueryParameter("q")
            ?: error("NodeLink $version: malformed stream reference")
        val stream = resolveSuspending(reference, connection, generation)
        val response = request(
            stream.removePrefix(connection.base),
            connection,
            generation,
            range = "bytes=0-4095",
            allowedCodes = setOf(200, 206),
            readBody = false
        )
        requireCurrentGeneration(generation)
        Session.add("Audio stream HTTP ${response.code} · NodeLink $version")
        "OK: NodeLink $version can search and stream"
    }

    suspend fun search(query: String, limit: Int): List<Track> =
        search(query, limit, Session.connection)

    internal suspend fun search(
        query: String,
        limit: Int,
        connection: ServerConnection
    ): List<Track> {
        require(limit >= 0) { "Search limit cannot be negative." }
        return search(query, limit, connection, generationSnapshot())
    }

    private suspend fun search(
        query: String,
        limit: Int,
        connection: ServerConnection,
        generation: Long
    ): List<Track> {
        val started = SystemClock.elapsedRealtime()
        ensureReady(connection, generation)
        val identifier = if (query.startsWith("http")) query else "ytsearch:$query"
        val result = get("/v4/loadtracks?identifier=${enc(identifier)}", connection, generation)
        val items = when (val type = result.optString("loadType")) {
            "track" -> listOfNotNull(result.optJSONObject("data"))
                .ifEmpty { throw IOException("Malformed NodeLink track response") }
            "search" -> result.optJSONArray("data")?.toObjectList()
                ?: throw IOException("Malformed NodeLink search response")
            "playlist" -> result.optJSONObject("data")?.optJSONArray("tracks")?.toObjectList()
                ?: throw IOException("Malformed NodeLink playlist response")
            "empty" -> emptyList()
            else -> throw IOException(
                "loadType ${type.ifEmpty { "missing" }}: " +
                    result.optJSONObject("data")?.optString("message").orEmpty()
            )
        }
        val tracks = items.mapNotNull { item ->
            requireCurrentGeneration(generation)
            parseTrack(item, connection, generation)
        }.take(limit)
        Session.add(
            "Search \"${query.take(60)}\" → ${tracks.size} tracks " +
                "(${SystemClock.elapsedRealtime() - started}ms)"
        )
        return tracks
    }

    private fun JSONArray.toObjectList(): List<JSONObject> =
        List(length()) { optJSONObject(it) }.filterNotNull()

    private fun parseTrack(
        item: JSONObject,
        connection: ServerConnection,
        generation: Long
    ): Track? {
        val info = item.optJSONObject("info") ?: return null
        val source = info.optString("sourceName").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val identifier = info.optString("identifier").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val encoded = item.optString("encoded").takeIf { it.isNotBlank() && it != "null" } ?: return null
        if (info.optBoolean("isStream")) return null
        val reference = info.optString("uri").takeIf { it.isNotBlank() && it != "null" } ?: identifier
        requireCurrentGeneration(generation)
        cacheStream(streamKey(connection, reference), streamUrl(encoded, connection))
        return Track(
            title = info.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: identifier,
            source = source,
            streamUrl = "lsm://track?q=${enc(reference)}",
            artist = info.optString("author").takeIf { it != "null" }.orEmpty(),
            durationMs = info.optLong("length"),
            artworkUrl = info.optString("artworkUrl").takeIf { it.isNotBlank() && it != "null" },
            id = "$source:$identifier"
        )
    }

    fun forget() {
        val (calls, continuations) = synchronized(callLock) {
            networkGeneration += 1
            activeCalls.toList() to activeContinuations.values.toList()
        }
        continuations.forEach { continuation ->
            continuation.cancel(CancellationException("NodeLink connection changed"))
        }
        calls.forEach(Call::cancel)
        synchronized(this) { streams.clear() }
        readyBase = ""
        readyAt = 0L
    }

    internal fun activeCallsSnapshot(): List<Call> = synchronized(callLock) { activeCalls.toList() }

    @Synchronized
    internal fun cachedStreamCount(): Int = streams.size
}
