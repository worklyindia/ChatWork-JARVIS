package com.worklyindia.aivoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyGenerator
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-only AES-GCM storage for optional proxy credentials. */
internal object PrismProxyCredentialVault {
    data class Credentials(val username: String, val password: String)
    private const val PREFS = "chatwork_prism_proxy_secure"
    private const val VALUE_KEY = "encrypted_credentials"
    private const val KEY_ALIAS = "chatwork_prism_proxy_credentials_key"

    @Synchronized fun save(context: Context, username: String, password: String) {
        require(username.length <= 256 && password.length <= 512)
        if (username.isBlank() && password.isBlank()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(VALUE_KEY).apply()
            return
        }
        val plain = username + "\u0000" + password
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(VALUE_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    @Synchronized fun read(context: Context): Credentials? {
        val packed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(VALUE_KEY, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val values = String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8).split('\u0000', limit = 2)
            require(values.size == 2)
            Credentials(values[0], values[1])
        }.getOrElse {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(VALUE_KEY).apply()
            throw IllegalStateException("Saved proxy credentials could not be decrypted. Re-enter them in Download Manager settings.")
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}
