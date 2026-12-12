package com.worklyindia.aivoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Per-host FTP credentials encrypted at rest with Android Keystore AES-GCM. */
internal object PrismFtpCredentialVault {
    data class Credentials(val username: String, val password: String)
    private const val PREFS = "chatwork_prism_ftp_secure"
    private const val KEY_ALIAS = "chatwork_prism_ftp_credential_key"

    @Synchronized
    fun save(context: Context, host: String, username: String, password: String) {
        val cleanHost = host.trim().lowercase()
        require(cleanHost.isNotBlank() && cleanHost.length <= 253)
        require(username.isNotBlank() && username.length <= 512 && password.length <= 2048)
        require(username.none { it.code == 10 || it.code == 13 || it.code == 0 } &&
            password.none { it.code == 10 || it.code == 13 || it.code == 0 })
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val payload = (username + "\n" + password).toByteArray(Charsets.UTF_8)
        val packed = cipher.iv + cipher.doFinal(payload)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(prefKey(cleanHost), Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    @Synchronized
    fun read(context: Context, host: String): Credentials? {
        val cleanHost = host.trim().lowercase()
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(prefKey(cleanHost), null) ?: return null
        return runCatching {
            val packed = Base64.decode(value, Base64.NO_WRAP)
            require(packed.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
            val plain = String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
            val split = plain.indexOf('\n')
            require(split >= 0)
            Credentials(plain.substring(0, split), plain.substring(split + 1))
        }.getOrElse {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(prefKey(cleanHost)).apply()
            throw IllegalStateException("Saved FTP credentials could not be decrypted. Save them again.")
        }
    }

    @Synchronized
    fun clear(context: Context, host: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(prefKey(host.trim().lowercase())).apply()
    }

    private fun prefKey(host: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(host.toByteArray(Charsets.UTF_8))
        return "host_" + digest.joinToString("") { "%02x".format(it) }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
