package com.worklyindia.aivoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * User-managed MCP server allow-list. Bearer credentials are AES-GCM encrypted
 * with a non-exportable Android Keystore key; failure to decrypt fails closed.
 */
object JarvisMcpServerStore {
    data class Entry(val endpoint: String, val allowedTools: Set<String>, val hasCredential: Boolean)

    private const val PREFS = "jarvis_mcp_servers"
    private const val SERVERS = "servers"
    private const val KEY_ALIAS = "chatwork.jarvis.mcp.credentials.v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    @Synchronized
    fun save(context: Context, endpoint: String, allowedTools: Set<String>, bearerToken: String?) {
        val normalized = normalizeEndpoint(endpoint)
        require(allowedTools.size <= 100)
        require(allowedTools.all { it.matches(Regex("[A-Za-z0-9_.-]{1,128}")) })
        require(bearerToken == null || bearerToken.length <= 7_000 && !bearerToken.contains('\n'))
        val all = readRaw(context)
        val existingRecord = all.optJSONObject(normalized)
        val existingCredential = existingRecord?.takeUnless { it.isNull("credential") }
            ?.optString("credential")?.takeIf { it.isNotBlank() }
        val credential = bearerToken?.takeIf { it.isNotBlank() }?.let(::encrypt) ?: existingCredential
        val record = JSONObject()
            .put("endpoint", normalized)
            .put("tools", JSONArray().apply { allowedTools.sorted().forEach { put(it) } })
            .put("discovered_tools", existingRecord?.optJSONArray("discovered_tools") ?: JSONArray())
            .put("credential", credential)
        all.put(normalized, record)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVERS, all.toString()).commit()) { "Could not save MCP server settings." }
    }

    @Synchronized
    fun list(context: Context): List<Entry> {
        val all = readRaw(context)
        return all.keys().asSequence().asIterable().mapNotNull { key ->
            all.optJSONObject(key)?.let { record ->
                val tools = record.optJSONArray("tools") ?: JSONArray()
                Entry(key, (0 until tools.length()).map { tools.optString(it) }.toSet(),
                    !record.isNull("credential") && record.optString("credential").isNotBlank())
            }
        }.toList()
    }

    @Synchronized
    fun authorizationHeader(context: Context, endpoint: String): String? {
        val normalized = normalizeEndpoint(endpoint)
        JarvisMcpOAuthPkce.accessToken(context, normalized)?.let { return "Bearer $it" }
        val record = readRaw(context).optJSONObject(normalized) ?: return null
        if (record.isNull("credential")) return null
        val encrypted = record.optString("credential", "")
        if (encrypted.isBlank()) return null
        val token = decrypt(encrypted)
        return "Bearer $token"
    }



    @Synchronized
    fun cacheTools(context: Context, endpoint: String, tools: List<JarvisMcpClient.Tool>) {
        val normalized = normalizeEndpoint(endpoint)
        val all = readRaw(context)
        val record = all.optJSONObject(normalized) ?: error("MCP server must be saved and trusted before discovery.")
        val cached = JSONArray()
        tools.take(100).forEach { tool ->
            cached.put(JSONObject()
                .put("name", tool.name)
                .put("description", tool.description.take(500))
                .put("inputSchema", tool.inputSchema)
                .put("readOnlyHint", tool.readOnlyHint)
                .put("destructiveHint", tool.destructiveHint)
                .put("idempotentHint", tool.idempotentHint))
        }
        record.put("discovered_tools", cached)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVERS, all.toString()).commit())
    }

    fun cachedTools(context: Context, endpoint: String): List<JarvisMcpClient.Tool> {
        val normalized = normalizeEndpoint(endpoint)
        val record = readRaw(context).optJSONObject(normalized) ?: return emptyList()
        val tools = record.optJSONArray("discovered_tools") ?: return emptyList()
        return (0 until tools.length()).mapNotNull { index ->
            val item = tools.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name")
            if (!name.matches(Regex("[A-Za-z0-9_.-]{1,128}"))) return@mapNotNull null
            JarvisMcpClient.Tool(
                name,
                item.optString("description").take(500),
                item.optJSONObject("inputSchema") ?: JSONObject(),
                item.optBoolean("readOnlyHint", false),
                item.optBoolean("destructiveHint", false),
                item.optBoolean("idempotentHint", false)
            )
        }
    }

    @Synchronized
    fun removeCredential(context: Context, endpoint: String): Boolean {
        val normalized = normalizeEndpoint(endpoint)
        val all = readRaw(context)
        val record = all.optJSONObject(normalized) ?: return false
        if (record.isNull("credential")) return false
        record.put("credential", JSONObject.NULL)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVERS, all.toString()).commit())
        return true
    }

    @Synchronized
    fun remove(context: Context, endpoint: String): Boolean {
        val all = readRaw(context)
        val normalized = normalizeEndpoint(endpoint)
        if (!all.has(normalized)) return false
        all.remove(normalized)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(SERVERS, all.toString()).commit())
        return true
    }

    fun trustedEndpoints(context: Context): Set<String> = list(context).map { it.endpoint }.toSet()

    private fun readRaw(context: Context): JSONObject = runCatching {
        JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SERVERS, "{}") ?: "{}")
    }.getOrElse { JSONObject() }

    private fun normalizeEndpoint(value: String): String {
        val uri = URI(value.trim()).normalize()
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "MCP server must use HTTPS." }
        require(uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "MCP URL must not contain username, password, query or fragment."
        }
        require(uri.path.orEmpty().length <= 500)
        val port = if (uri.port == 443) -1 else uri.port
        return URI("https", null, uri.host.lowercase(), port, uri.path.orEmpty().ifBlank { "/" }, null, null)
            .toASCIIString().trimEnd('/')
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val packed = Base64.decode(value, Base64.NO_WRAP)
        require(packed.size > 12) { "Stored MCP credential is invalid." }
        val iv = packed.copyOfRange(0, 12)
        val encrypted = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }
}
