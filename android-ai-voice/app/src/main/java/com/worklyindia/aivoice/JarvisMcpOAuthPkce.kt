package com.worklyindia.aivoice

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Generic OAuth 2.0 authorization-code + PKCE (S256) for public MCP clients.
 * No client secret is accepted or stored. Pending state/verifier and returned
 * access/refresh tokens are encrypted with Android Keystore AES-GCM.
 */
object JarvisMcpOAuthPkce {
    const val REDIRECT_URI = "chatwork://oauth/mcp"
    private const val PREFS = "jarvis_mcp_oauth_pkce"
    private const val PENDING = "pending"
    private const val KEY_ALIAS = "chatwork.jarvis.mcp.oauth.v1"
    private const val KEYSTORE = "AndroidKeyStore"

    data class Pending(
        val serverEndpoint: String,
        val tokenEndpoint: String,
        val clientId: String,
        val scope: String,
        val state: String,
        val verifier: String
    )

    fun begin(
        context: Context,
        serverEndpoint: String,
        authorizationEndpoint: String,
        tokenEndpoint: String,
        clientId: String,
        scope: String
    ): String {
        require(serverEndpoint.startsWith("https://", true)) { "MCP server must use HTTPS." }
        validateHttpsEndpoint(authorizationEndpoint, "Authorization endpoint")
        validateHttpsEndpoint(tokenEndpoint, "Token endpoint")
        require(clientId.isNotBlank() && clientId.length <= 500) { "OAuth client ID is required." }
        require(scope.length <= 1000) { "OAuth scope is too long." }

        val verifier = randomUrlSafe(32)
        val state = randomUrlSafe(32)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        val pending = JSONObject()
            .put("server", serverEndpoint)
            .put("token_endpoint", tokenEndpoint)
            .put("client_id", clientId)
            .put("scope", scope)
            .put("state", state)
            .put("verifier", verifier)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PENDING, encrypt(pending.toString())).commit()) {
            "Could not securely save the OAuth transaction."
        }

        return Uri.parse(authorizationEndpoint).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .apply { if (scope.isNotBlank()) appendQueryParameter("scope", scope) }
            .build().toString()
    }

    /** Consumes the pending transaction once and validates OAuth state. */
    @Synchronized
    fun consumePending(context: Context, returnedState: String): Pending? {
        if (returnedState.isBlank() || returnedState.length > 256) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(PENDING, null) ?: return null
        val data = runCatching { JSONObject(decrypt(encrypted)) }.getOrNull() ?: return null
        if (!MessageDigest.isEqual(
                data.optString("state").toByteArray(Charsets.UTF_8),
                returnedState.toByteArray(Charsets.UTF_8)
            )
        ) return null
        check(prefs.edit().remove(PENDING).commit()) { "Could not consume the pending OAuth state." }
        return Pending(
            serverEndpoint = data.optString("server"),
            tokenEndpoint = data.optString("token_endpoint"),
            clientId = data.optString("client_id"),
            scope = data.optString("scope"),
            state = data.optString("state"),
            verifier = data.optString("verifier")
        ).takeIf { it.serverEndpoint.isNotBlank() && it.verifier.isNotBlank() }
    }

    fun exchangeCode(context: Context, pending: Pending, code: String): Boolean {
        require(code.isNotBlank() && code.length <= 4096) { "OAuth authorization code is invalid." }
        val response = postForm(pending.tokenEndpoint, linkedMapOf(
            "grant_type" to "authorization_code",
            "client_id" to pending.clientId,
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "code_verifier" to pending.verifier
        ))
        saveTokens(context, pending.serverEndpoint, pending.tokenEndpoint, pending.clientId, response)
        return true
    }

    @Synchronized
    fun accessToken(context: Context, serverEndpoint: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = tokenKey(serverEndpoint)
        val encrypted = prefs.getString(key, null) ?: return null
        val bundle = runCatching { JSONObject(decrypt(encrypted)) }.getOrNull() ?: return null
        val access = bundle.optString("access_token").takeIf { it.isNotBlank() } ?: return null
        val expiry = bundle.optLong("expires_at", Long.MAX_VALUE)
        if (expiry > System.currentTimeMillis() + 60_000L) return access
        val refresh = bundle.optString("refresh_token")
        if (refresh.isBlank()) return access.takeIf { expiry > System.currentTimeMillis() }
        val response = runCatching {
            postForm(bundle.optString("token_endpoint"), linkedMapOf(
                "grant_type" to "refresh_token",
                "client_id" to bundle.optString("client_id"),
                "refresh_token" to refresh
            ))
        }.getOrNull() ?: return null
        saveTokens(context, serverEndpoint, bundle.optString("token_endpoint"), bundle.optString("client_id"), response, bundle)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
            ?.let { runCatching { JSONObject(decrypt(it)).optString("access_token") }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
    }

    fun hasStoredAccessToken(context: Context, serverEndpoint: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(tokenKey(serverEndpoint))

    fun clear(context: Context, serverEndpoint: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(tokenKey(serverEndpoint)).apply()
    }

    private fun saveTokens(
        context: Context,
        serverEndpoint: String,
        tokenEndpoint: String,
        clientId: String,
        response: JSONObject,
        previous: JSONObject? = null
    ) {
        val access = response.optString("access_token")
        require(response.optString("token_type", "Bearer").equals("Bearer", true)) {
            "Only Bearer OAuth tokens are supported for MCP."
        }
        require(access.isNotBlank() && access.length <= 16_000) { "OAuth token response did not contain a valid access_token." }
        val refresh = response.optString("refresh_token").ifBlank { previous?.optString("refresh_token").orEmpty() }
        val expiresIn = response.optLong("expires_in", 3600L).coerceIn(60L, 31_536_000L)
        val bundle = JSONObject()
            .put("access_token", access)
            .put("refresh_token", refresh)
            .put("expires_at", System.currentTimeMillis() + expiresIn * 1000L)
            .put("token_endpoint", tokenEndpoint)
            .put("client_id", clientId)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(tokenKey(serverEndpoint), encrypt(bundle.toString())).commit()) {
            "Could not securely save OAuth tokens."
        }
    }

    private fun postForm(endpoint: String, values: Map<String, String>): JSONObject {
        validateHttpsEndpoint(endpoint, "Token endpoint")
        val body = values.entries.joinToString("&") { (key, value) ->
            URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
        }
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val output = StringBuilder()
                val buffer = CharArray(4096)
                while (output.length < 64_000) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, 64_000 - output.length))
                    if (read < 0) break
                    output.append(buffer, 0, read)
                }
                output.toString()
            }.orEmpty()
            require(status in 200..299) { "OAuth token exchange failed (HTTP $status): ${response.take(500)}" }
            return JSONObject(response)
        } finally { connection.disconnect() }
    }

    private fun validateHttpsEndpoint(value: String, label: String) {
        val uri = Uri.parse(value.trim())
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null) { "$label must be a valid HTTPS URL." }
    }

    private fun tokenKey(serverEndpoint: String): String = "tokens_" + Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(serverEndpoint.toByteArray(Charsets.UTF_8)),
        Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    )

    private fun randomUrlSafe(bytes: Int): String {
        val value = ByteArray(bytes)
        SecureRandom().nextBytes(value)
        return Base64.encodeToString(value, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val packed = Base64.decode(value, Base64.NO_WRAP)
        require(packed.size > 12) { "Encrypted OAuth data is invalid." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        return String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
    }
}
