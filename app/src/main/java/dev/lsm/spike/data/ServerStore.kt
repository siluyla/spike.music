package dev.lsm.spike.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.lsm.spike.core.Session
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Server(
    val id: String, val name: String, val host: String, val port: Int,
    val secure: Boolean, val timeoutSec: Int, val secret: String
) {
    val base get() = (if (secure) "https" else "http") + "://" +
        (if (':' in host) "[$host]" else host) + ":$port"
}

/** Passwords are AES-GCM encrypted with a key that never leaves the Android Keystore. */
object ServerStore {
    private fun prefs(c: Context) = c.getSharedPreferences("servers", Context.MODE_PRIVATE)

    data class LoadResult(val servers: List<Server>, val error: String? = null)

    internal fun validHost(host: String): Boolean {
        if (host.isBlank()) return false
        if (':' in host) {
            if (!Regex("[0-9A-Fa-f:]+").matches(host)) return false
            return runCatching { InetAddress.getByName(host) is Inet6Address }.getOrDefault(false)
        }
        if (!Regex("[A-Za-z0-9._-]+").matches(host) ||
            host.startsWith('.') || ".." in host
        ) return false
        if ('.' in host && host.all { it.isDigit() || it == '.' }) {
            val octets = host.split('.')
            return octets.size == 4 && octets.all {
                it.toIntOrNull()?.let { part -> part in 0..255 } == true
            }
        }
        return true
    }

    internal fun validationError(server: Server): String? = when {
        server.id.isBlank() -> "Server ID cannot be empty."
        server.name.isBlank() -> "Server name cannot be empty."
        !validHost(server.host) ->
            "Enter a valid host name or IP address."
        server.port !in 1..65535 -> "Port must be between 1 and 65535."
        server.timeoutSec !in 1..60 -> "Timeout must be between 1 and 60 seconds."
        else -> null
    }

    private fun decodeServer(value: Any?): Server? {
        val obj = value as? JSONObject ?: return null
        val id = obj.opt("id") as? String ?: return null
        val name = obj.opt("name") as? String ?: return null
        val host = obj.opt("host") as? String ?: return null
        val portValue = obj.opt("port") as? Number ?: return null
        val port = portValue.toInt().takeIf { portValue.toDouble() == it.toDouble() } ?: return null
        val secure = obj.opt("secure") as? Boolean ?: return null
        val timeoutValue = obj.opt("timeout") as? Number ?: return null
        val timeout = timeoutValue.toInt().takeIf { timeoutValue.toDouble() == it.toDouble() } ?: return null
        val secret = obj.opt("secret") as? String ?: return null
        val server = Server(id, name, host, port, secure, timeout, secret)
        return server.takeIf { validationError(it) == null }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("server-passwords", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("server-passwords",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(
            c.iv + c.doFinal(plain.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP
        )
    }

    private fun decrypt(secret: String): String {
        val b = Base64.decode(secret, Base64.NO_WRAP)
        require(b.size > 12) { "Saved password is malformed." }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12), StandardCharsets.UTF_8)
    }

    fun load(c: Context): LoadResult {
        val raw = prefs(c).getString("list", "[]").orEmpty()
        return parseServerList(raw)
    }

    internal fun parseServerList(raw: String): LoadResult {
        val array = try {
            JSONArray(raw)
        } catch (_: org.json.JSONException) {
            return LoadResult(
                emptyList(),
                "Saved server settings are malformed. The original data was preserved; " +
                    "export the app data before attempting recovery."
            )
        }
        val servers = ArrayList<Server>()
        var invalidEntries = 0
        for (index in 0 until array.length()) {
            val server = decodeServer(array.opt(index))
            if (server == null) invalidEntries++ else servers.add(server)
        }
        val message = if (invalidEntries == 0) null else
            "$invalidEntries saved server entr${if (invalidEntries == 1) "y is" else "ies are"} " +
                "invalid and were skipped. Their original data was preserved."
        return LoadResult(servers, message)
    }

    /**
     * Preserve malformed settings verbatim before resetting the active list.
     * The backup remains in private preferences under the returned key.
     */
    fun backupAndResetMalformed(c: Context): String {
        val preferences = prefs(c)
        val raw = preferences.getString("list", "[]").orEmpty()
        try {
            JSONArray(raw)
            throw IllegalStateException("Server settings are valid; recovery is not needed.")
        } catch (error: org.json.JSONException) {
            val backupKey = "list_backup_${System.currentTimeMillis()}"
            check(preferences.edit().putString(backupKey, raw).putString("list", "[]").commit()) {
                "Could not save the recovery backup."
            }
            return backupKey
        }
    }

    fun list(c: Context): List<Server> = load(c).servers

    fun save(c: Context, servers: List<Server>) {
        servers.forEach { server ->
            validationError(server)?.let { throw IllegalArgumentException(it) }
        }
        val prefs = prefs(c)
        val raw = prefs.getString("list", "[]").orEmpty()
        val existing = try {
            JSONArray(raw)
        } catch (error: org.json.JSONException) {
            throw IllegalStateException(
                "Saved server settings are malformed and were not overwritten.", error
            )
        }
        val a = JSONArray()
        for (index in 0 until existing.length()) {
            val entry = existing.opt(index)
            if (decodeServer(entry) == null) a.put(entry)
        }
        servers.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                .put("port", it.port).put("secure", it.secure).put("timeout", it.timeoutSec)
                .put("secret", it.secret))
        }
        prefs.edit().putString("list", a.toString()).apply()
    }

    fun activeId(c: Context): String? = prefs(c).getString("active", null)

    fun activate(c: Context, id: String? = activeId(c)): String? {
        val s = id?.let { load(c).servers.find { server -> server.id == it } }
        val password = try {
            if (s == null || s.secret.isEmpty()) "" else decrypt(s.secret)
        } catch (error: Exception) {
            prefs(c).edit().putString("active", id).apply()
            Session.configureServer("", "", (s?.timeoutSec ?: 10) * 1000)
            val message = "The saved password could not be decrypted. Edit this server and re-enter it."
            Session.add("Server credential unavailable: ${error.javaClass.simpleName}")
            return message
        }
        prefs(c).edit().putString("active", id).apply()
        Session.configureServer(s?.base.orEmpty(), password, (s?.timeoutSec ?: 10) * 1000)
        return if (id != null && s == null) {
            "The selected server is missing or invalid. Existing saved data was preserved."
        } else null
    }
}
