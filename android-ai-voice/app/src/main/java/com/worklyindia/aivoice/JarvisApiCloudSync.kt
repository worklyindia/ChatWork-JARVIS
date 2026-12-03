package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Authenticated Supabase RPC bridge for durable, encrypted JARVIS API credentials. */
object JarvisApiCloudSync {
    private fun request(context: Context, path: String, body: JSONObject, bearer: String, retry: Boolean = true): String {
        val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 25000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $bearer")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401 && retry) {
                val refresh = SecureDeviceTokenStore.readRefreshToken(context)
                    ?: error("Your Workly session expired. Please sign in again.")
                val refreshed = refreshSession(context, refresh)
                return request(context, path, body, refreshed, false)
            }
            if (code !in 200..299) {
                val error = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                throw IllegalStateException(error.optString("message").ifBlank {
                    error.optString("details").ifBlank { "Supabase API sync failed (HTTP $code)." }
                })
            }
            return raw
        } finally {
            connection.disconnect()
        }
    }

    private fun refreshSession(context: Context, refreshToken: String): String {
        val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/auth/v1/token?grant_type=refresh_token")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        }
        try {
            connection.outputStream.use {
                it.write(JSONObject().put("refresh_token", refreshToken).toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Workly sign-in expired. Please sign in again." }
            val json = JSONObject(raw)
            val access = json.optString("access_token")
            val nextRefresh = json.optString("refresh_token")
            check(access.isNotBlank() && nextRefresh.isNotBlank()) { "Could not refresh Workly sign-in." }
            SecureDeviceTokenStore.saveAuthSession(context, access, nextRefresh)
            return access
        } finally {
            connection.disconnect()
        }
    }

    private fun accessToken(context: Context): String =
        SecureDeviceTokenStore.readAccessToken(context)
            ?: error("Sign in to your Workly India account before saving JARVIS APIs.")

    fun syncFromCloud(context: Context) {
        if (!JarvisPrivacyControls.isApiVaultSyncEnabled(context)) return
        val token = accessToken(context)
        val previousLocal = JarvisApiStore.entries(context)
        var array = JSONArray(request(context, "/rest/v1/rpc/jarvis_api_list", JSONObject(), token))
        // One-time migration: preserve APIs from older app builds when the cloud vault is still empty.
        if (array.length() == 0 && previousLocal.isNotEmpty()) {
            previousLocal.forEachIndexed { index, entry ->
                val saveBody = JSONObject()
                    .put("p_provider", entry.provider.id)
                    .put("p_model", entry.model)
                    .put("p_endpoint", entry.endpoint)
                    .put("p_api_key", entry.apiKey)
                    .put("p_priority", index + 1)
                request(context, "/rest/v1/rpc/jarvis_api_save", saveBody, token)
            }
            array = JSONArray(request(context, "/rest/v1/rpc/jarvis_api_list", JSONObject(), token))
        }
        // Explicit opt-in merge: this phone's current encrypted local entries win
        // for matching providers; cloud-only providers are preserved and downloaded.
        if (array.length() > 0 && previousLocal.isNotEmpty()) {
            previousLocal.forEachIndexed { index, entry ->
                val saveBody = JSONObject()
                    .put("p_provider", entry.provider.id)
                    .put("p_model", entry.model)
                    .put("p_endpoint", entry.endpoint)
                    .put("p_api_key", entry.apiKey)
                    .put("p_priority", index + 1)
                request(context, "/rest/v1/rpc/jarvis_api_save", saveBody, token)
            }
            array = JSONArray(request(context, "/rest/v1/rpc/jarvis_api_list", JSONObject(), token))
        }
        val entries = mutableListOf<JarvisApiStore.Entry>()
        for (i in 0 until array.length()) {
            val row = array.getJSONObject(i)
            val provider = JarvisApiStore.catalog.firstOrNull { it.id == row.optString("provider") } ?: continue
            val key = row.optString("api_key")
            if (key.isBlank()) continue
            entries.add(JarvisApiStore.Entry(
                row.optString("id"), provider, key,
                row.optString("model", provider.model),
                row.optString("endpoint", provider.endpoint)
            ))
        }
        JarvisApiStore.replaceAll(context, entries)
    }

    fun save(context: Context, provider: String, model: String, endpoint: String, key: String, priority: Int) {
        if (!JarvisPrivacyControls.isApiVaultSyncEnabled(context)) {
            val selectedProvider = JarvisApiStore.catalog.firstOrNull { it.id == provider }
                ?: error("Unsupported AI provider.")
            val local = JarvisApiStore.entries(context).toMutableList()
            val existing = local.indexOfFirst { it.provider.id == provider }
            val id = if (existing >= 0) local.removeAt(existing).id else "local_" + UUID.randomUUID().toString()
            val entry = JarvisApiStore.Entry(id, selectedProvider, key, model, endpoint)
            local.add((priority - 1).coerceIn(0, local.size), entry)
            JarvisApiStore.replaceAll(context, local)
            return
        }
        val body = JSONObject()
            .put("p_provider", provider)
            .put("p_model", model)
            .put("p_endpoint", endpoint)
            .put("p_api_key", key)
            .put("p_priority", priority)
        request(context, "/rest/v1/rpc/jarvis_api_save", body, accessToken(context))
        syncFromCloud(context)
    }

    fun delete(context: Context, id: String) {
        if (!JarvisPrivacyControls.isApiVaultSyncEnabled(context)) {
            JarvisApiStore.replaceAll(context, JarvisApiStore.entries(context).filterNot { it.id == id })
            return
        }
        request(context, "/rest/v1/rpc/jarvis_api_delete",
            JSONObject().put("p_id", id), accessToken(context))
        syncFromCloud(context)
    }

    fun reorder(context: Context, entries: List<JarvisApiStore.Entry>) {
        if (!JarvisPrivacyControls.isApiVaultSyncEnabled(context)) {
            JarvisApiStore.replaceAll(context, entries)
            return
        }
        val ids = JSONArray()
        entries.forEach { ids.put(it.id) }
        request(context, "/rest/v1/rpc/jarvis_api_reorder",
            JSONObject().put("p_ids", ids), accessToken(context))
        syncFromCloud(context)
    }

    /** Delete every account-vault credential while leaving this phone's encrypted local copy intact. */
    fun deleteCloudVault(context: Context) {
        val token = accessToken(context)
        val array = JSONArray(request(context, "/rest/v1/rpc/jarvis_api_list", JSONObject(), token))
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val id = row.optString("id")
            if (id.isNotBlank()) request(
                context,
                "/rest/v1/rpc/jarvis_api_delete",
                JSONObject().put("p_id", id),
                token
            )
        }
    }
}
