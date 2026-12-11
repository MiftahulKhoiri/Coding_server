package id.codingserver.android.data.settings

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Tokens(val access: String, val refresh: String, val accessExpiresAt: Long)

/**
 * Token disimpan terenkripsi AES-256-GCM dengan kunci yang dibuat & disimpan di Android Keystore
 * (kunci tidak pernah keluar dari Keystore). Tidak pernah disimpan plaintext.
 *
 * Menggantikan androidx.security:security-crypto (EncryptedSharedPreferences) yang sudah deprecated.
 * File lama ("cs_tokens") dihapus sekali saat pertama dibuka → cukup login ulang satu kali.
 * Bila Keystore tidak bisa dipakai sama sekali, token hanya disimpan di memori (hilang saat aplikasi
 * ditutup) — aplikasi tetap bisa dibuka.
 */
class TokenStore(context: Context) {
    private val prefs: SharedPreferences? = runCatching {
        context.deleteSharedPreferences(LEGACY_FILE) // format security-crypto lama
        key() // pastikan Keystore bisa dipakai sebelum menyimpan apa pun
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }.getOrNull()

    private val memory = HashMap<String, Tokens>()

    @Synchronized
    fun get(serverId: String): Tokens? {
        val p = prefs ?: return memory[serverId]
        return runCatching {
            val a = decrypt(p.getString("$serverId.access", null) ?: return null)
            val r = decrypt(p.getString("$serverId.refresh", null) ?: return null)
            Tokens(a, r, p.getLong("$serverId.exp", 0))
        }.getOrElse {
            // Kunci Keystore berganti (mis. setelah restore backup/instal ulang): data tidak terbaca → login ulang.
            clear(serverId)
            null
        }
    }

    @Synchronized
    fun put(serverId: String, t: Tokens) {
        val p = prefs ?: run { memory[serverId] = t; return }
        runCatching {
            p.edit()
                .putString("$serverId.access", encrypt(t.access))
                .putString("$serverId.refresh", encrypt(t.refresh))
                .putLong("$serverId.exp", t.accessExpiresAt)
                .apply()
        }.onFailure { memory[serverId] = t }
    }

    @Synchronized
    fun clear(serverId: String) {
        memory.remove(serverId)
        prefs?.edit()?.remove("$serverId.access")?.remove("$serverId.refresh")?.remove("$serverId.exp")?.apply()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val raw = Base64.decode(stored, Base64.NO_WRAP)
        require(raw.size > IV_BYTES) { "data token rusak" }
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
        return String(c.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val FILE = "cs_tokens_v2"
        const val LEGACY_FILE = "cs_tokens"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "cs_token_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
