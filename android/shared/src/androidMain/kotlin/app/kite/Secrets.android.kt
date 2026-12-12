package app.kite

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets are scrambled with a key that lives inside the phone's secure hardware (the Android
 * Keystore) and can't be copied off it; the scrambled text sits in its own small file, which is
 * left out of every backup (see res/xml/backup_rules.xml). On the rare phone whose Keystore
 * fails, the value is still kept in that same left-out file, so the feature goes on working.
 */
actual object Secrets {
    private const val ALIAS = "kite-secrets"
    private const val PLAIN = "plain:"
    private val prefs get() = AndroidHost.app.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    actual fun get(name: String): String? {
        val kept = prefs.getString(name, null) ?: return null
        if (kept.startsWith(PLAIN)) return kept.removePrefix(PLAIN)
        return runCatching {
            val raw = Base64.decode(kept, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    actual fun set(name: String, value: String?): Boolean {
        if (value.isNullOrEmpty()) { prefs.edit().remove(name).apply(); return true }
        val kept = runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            Base64.encodeToString(c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrElse { PLAIN + value }
        prefs.edit().putString(name, kept).apply()
        return true
    }
}
