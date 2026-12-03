package com.worklyindia.aivoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Private, encrypted Home Assistant pairing settings. Never logs or exports bearer tokens. */
object JarvisHomeAssistantStore {
    data class Connection(val endpoint: String, val token: String, val allowedServices: Set<String>)

    private const val PREFS = "jarvis_home_assistant"
    private const val CONFIG = "connection"
    private const val KEY_ALIAS = "chatwork.jarvis.homeassistant.v1"

    @Synchronized
    fun save(context: Context, endpoint: String, token: String, allowedServices: Set<String>) {
        val normalized = JarvisHomeAssistantClient.validateBaseEndpoint(endpoint).toASCIIString().trimEnd('/')
        require(token.isNotBlank() && token.length <= 8_192 && token.none { it.isISOControl() }) {
            "Home Assistant long-lived access token is invalid."
        }
        require(allowedServices.size <= 100 && allowedServices.all {
            it.matches(Regex("[a-z][a-z0-9_]{0,63}\\.[a-z][a-z0-9_]{0,63}"))
        }) { "Invalid Home Assistant service allow-list." }
        val payload = JSONObject()
            .put("endpoint", normalized)
            .put("token", token)
            .put("services", JSONArray().apply { allowedServices.sorted().forEach { put(it) } })
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(CONFIG, encrypt(payload.toString())).commit()) {
            "Could not securely save Home Assistant pairing."
        }
    }

    @Synchronized
    fun load(context: Context): Connection? {
        val encrypted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CONFIG, null)
            ?: return null
        val data = runCatching { JSONObject(decrypt(encrypted)) }.getOrNull() ?: return null
        val endpoint = runCatching {
            JarvisHomeAssistantClient.validateBaseEndpoint(data.optString("endpoint")).toASCIIString().trimEnd('/')
        }.getOrNull() ?: return null
        val token = data.optString("token").takeIf { it.isNotBlank() && it.length <= 8_192 } ?: return null
        val services = data.optJSONArray("services") ?: JSONArray()
        val allowList = (0 until services.length()).map { services.optString(it) }
            .filter { it.matches(Regex("[a-z][a-z0-9_]{0,63}\\.[a-z][a-z0-9_]{0,63}")) }
            .toSet()
        return Connection(endpoint, token, allowList)
    }

    @Synchronized
    fun clear(context: Context) {
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(CONFIG).commit()) {
            "Could not remove Home Assistant pairing."
        }
    }

    fun isConfigured(context: Context): Boolean = load(context) != null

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

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 12) { "Stored Home Assistant pairing is invalid." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}
