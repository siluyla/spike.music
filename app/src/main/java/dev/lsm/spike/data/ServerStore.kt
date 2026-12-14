package dev.lsm.spike.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.lsm.spike.core.Session
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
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
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(secret: String): String {
        val b = Base64.decode(secret, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12))
    }

    fun list(c: Context): List<Server> {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        return List(a.length()) { i ->
            a.getJSONObject(i).run {
                Server(getString("id"), getString("name"), getString("host"), getInt("port"),
                    getBoolean("secure"), getInt("timeout"), getString("secret"))
            }
        }
    }

    fun save(c: Context, servers: List<Server>) {
        val a = JSONArray()
        servers.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                .put("port", it.port).put("secure", it.secure).put("timeout", it.timeoutSec)
                .put("secret", it.secret))
        }
        prefs(c).edit().putString("list", a.toString()).apply()
    }

    fun activeId(c: Context): String? = prefs(c).getString("active", null)

    fun activate(c: Context, id: String? = activeId(c)) {
        prefs(c).edit().putString("active", id).apply()
        val s = list(c).find { it.id == id }
        val password = s?.let { runCatching { decrypt(it.secret) }.getOrNull() }.orEmpty()
        Session.configureServer(s?.base.orEmpty(), password, (s?.timeoutSec ?: 10) * 1000)
    }
}
