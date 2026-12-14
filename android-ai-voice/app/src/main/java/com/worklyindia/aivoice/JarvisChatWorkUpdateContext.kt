package com.worklyindia.aivoice

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Gives JARVIS a trustworthy ChatWork update state by comparing the installed
 * package versionCode with the newest publicly published release row.
 *
 * Only published releases are considered. Results are cached locally to avoid
 * adding a network request to every AI turn; explicit update questions bypass
 * the cache. No download/install is triggered here.
 */
internal object JarvisChatWorkUpdateContext {
    private const val PREFS = "jarvis_chatwork_update_context"
    private const val KEY_CHECKED_AT = "checked_at"
    private const val KEY_RELEASE = "published_release"
    private val cacheTtlMs = TimeUnit.MINUTES.toMillis(10)

    fun snapshot(context: Context, forceRefresh: Boolean = false): String {
        val app = context.applicationContext
        val installed = installedVersion(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val checkedAt = prefs.getLong(KEY_CHECKED_AT, 0L)
        val cached = prefs.getString(KEY_RELEASE, null)
        val cacheFresh = checkedAt > 0L && System.currentTimeMillis() - checkedAt < cacheTtlMs

        var effectiveCheckedAt = checkedAt
        var refreshFailed = false
        val release = if (!forceRefresh && cacheFresh && !cached.isNullOrBlank()) {
            runCatching { JSONObject(cached) }.getOrNull()
        } else {
            val fresh = fetchPublishedRelease(app)
            if (fresh == null) {
                refreshFailed = true
                cached?.let { runCatching { JSONObject(it) }.getOrNull() }
            } else {
                effectiveCheckedAt = System.currentTimeMillis()
                prefs.edit()
                    .putString(KEY_RELEASE, fresh.toString())
                    .putLong(KEY_CHECKED_AT, effectiveCheckedAt)
                    .apply()
                fresh
            }
        }

        if (release == null) {
            return "ChatWork update status: could not be checked because the update service is unavailable. " +
                "Installed version: ${installed.name} (versionCode ${installed.code}). Do not guess whether an update is ready."
        }

        val latestCode = release.optLong("version_code", 0L)
        val latestName = release.optString("version_name", "").ifBlank { latestCode.toString() }
        val checkedText = if (refreshFailed || (effectiveCheckedAt > 0L && (System.currentTimeMillis() - effectiveCheckedAt >= cacheTtlMs))) {
            " Cached status; latest refresh attempt failed."
        } else ""

        if (latestCode <= 0L) {
            return "ChatWork update status: published release data is invalid; do not guess. " +
                "Installed version: ${installed.name} (versionCode ${installed.code})."
        }

        val status = when {
            installed.code < latestCode ->
                "ChatWork update ready: version $latestName is available. Currently installed: ${installed.name} " +
                    "(versionCode ${installed.code}). This update is NOT installed on this phone yet."
            installed.code == latestCode ->
                "ChatWork is up to date. Installed version: ${installed.name} (versionCode ${installed.code}); " +
                    "the published ChatWork update is already installed."
            else ->
                "Installed ChatWork version ${installed.name} (versionCode ${installed.code}) is newer than the " +
                    "newest published release record $latestName (versionCode $latestCode). No newer published update is listed; " +
                    "do not claim the release feed itself is current."
        }
        val notes = release.optString("release_notes", "").trim().take(500)
        return buildString {
            append(status)
            if (notes.isNotBlank() && installed.code < latestCode) append(" Published update notes: $notes")
            append(checkedText)
        }
    }

    private data class InstalledVersion(val name: String, val code: Long)

    @Suppress("DEPRECATION")
    private fun installedVersion(context: Context): InstalledVersion = runCatching {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        InstalledVersion(info.versionName ?: BuildConfig.VERSION_NAME, code)
    }.getOrElse { InstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong()) }

    private fun fetchPublishedRelease(context: Context): JSONObject? {
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') +
            "/rest/v1/chatwork_app_releases?select=version_code,version_name,release_notes,is_published" +
            "&is_published=eq.true&order=version_code.desc&limit=1"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4500
            readTimeout = 4500
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            val rows = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            if (rows.length() == 0) return null
            rows.getJSONObject(0).takeIf {
                it.optBoolean("is_published", true) && it.optLong("version_code", 0L) > 0L
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
