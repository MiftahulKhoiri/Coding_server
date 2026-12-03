package id.codingserver.android.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class Tokens(val access: String, val refresh: String, val accessExpiresAt: Long)

/**
 * Token disimpan terenkripsi (AES-256-GCM) dengan kunci di Android Keystore.
 * Tidak pernah disimpan plaintext. Bila penyimpanan terenkripsi tidak bisa dibuka sama sekali,
 * token hanya disimpan di memori (hilang saat aplikasi ditutup) — aplikasi tetap bisa dibuka.
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences? = try {
        open(context)
    } catch (e: Exception) {
        // File token rusak / kunci Keystore tidak cocok (mis. setelah instal ulang atau restore backup):
        // dulu ini membuat aplikasi crash setiap dibuka. Hapus file lalu buat baru — cukup login ulang.
        runCatching { context.deleteSharedPreferences(FILE) }
        runCatching { open(context) }.getOrNull()
    }

    private val memory = HashMap<String, Tokens>()

    private fun open(context: Context): SharedPreferences {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            context, FILE, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @Synchronized
    fun get(serverId: String): Tokens? {
        val p = prefs ?: return memory[serverId]
        return runCatching {
            val a = p.getString("$serverId.access", null) ?: return null
            val r = p.getString("$serverId.refresh", null) ?: return null
            Tokens(a, r, p.getLong("$serverId.exp", 0))
        }.getOrNull()
    }

    @Synchronized
    fun put(serverId: String, t: Tokens) {
        val p = prefs ?: run { memory[serverId] = t; return }
        p.edit()
            .putString("$serverId.access", t.access)
            .putString("$serverId.refresh", t.refresh)
            .putLong("$serverId.exp", t.accessExpiresAt)
            .apply()
    }

    @Synchronized
    fun clear(serverId: String) {
        memory.remove(serverId)
        prefs?.edit()?.remove("$serverId.access")?.remove("$serverId.refresh")?.remove("$serverId.exp")?.apply()
    }

    private companion object { const val FILE = "cs_tokens" }
}
