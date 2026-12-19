package com.worklyindia.aivoice

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import kotlin.concurrent.thread

/** Annual Supabase calendar with a year-scoped on-device cache. */
object ChatWorkFestivalCalendar {
    private const val PREFS = "chatwork_festival_calendar"
    private const val YEAR = "year"
    private const val DATA = "festivals_json"
    fun currentYear() = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).get(Calendar.YEAR)
    fun hasCurrentYear(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getInt(YEAR, -1) == currentYear() && p.contains(DATA)
    }
    fun cached(context: Context) = runCatching {
        JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA, "[]"))
    }.getOrDefault(JSONArray())
    fun ensureCurrentYear(context: Context, done: (() -> Unit)? = null) {
        if (hasCurrentYear(context)) { done?.invoke(); return }
        val app = context.applicationContext
        thread(name = "ChatWork-festival-sync") {
            var conn: HttpURLConnection? = null
            try {
                val name = URLEncoder.encode("Google Calendar API JSON", "UTF-8")
                conn = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') +
                    "/rest/v1/google_calendar_api?select=data&name=eq." + name + "&limit=1")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 12000; readTimeout = 12000
                    setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode !in 200..299) return@thread
                val data = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    .optJSONObject(0)?.optJSONObject("data") ?: return@thread
                val source = data.optJSONArray("festivals") ?: return@thread
                val unique = LinkedHashMap<String, JSONObject>()
                for (i in 0 until source.length().coerceAtMost(500)) {
                    val row = source.optJSONObject(i) ?: continue
                    val date = row.optString("date")
                    val nameText = row.optString("name").trim()
                    if (!date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) || nameText.isBlank()) continue
                    val isNavratriStart = nameText.contains("navratri", true) &&
                        !Regex("\\b(last|end|day\\s*[2-9])\\b", RegexOption.IGNORE_CASE).containsMatchIn(nameText)
                    if (!isNavratriStart) {
                        unique["$date|$nameText"] = JSONObject().put("date", date).put("name", nameText)
                    } else {
                        val base = nameText.replace(Regex("^first\\s+day\\s+of\\s+", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("\\s+day\\s*1\\s*$", RegexOption.IGNORE_CASE), "").trim()
                        val parts = date.split("-").map { it.toInt() }
                        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                            set(parts[0], parts[1] - 1, parts[2], 0, 0, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        for (day in 1..9) {
                            if (day > 1) cal.add(Calendar.DAY_OF_MONTH, 1)
                            val d = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                                .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(cal.time)
                            val n = "$base Day $day"
                            unique["$d|$n"] = JSONObject().put("date", d).put("name", n)
                        }
                    }
                }
                val output = JSONArray()
                unique.values.sortedBy { it.optString("date") }.forEach { output.put(it) }
                if (output.length() > 0) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(YEAR, currentYear()).putString(DATA, output.toString()).commit()
            } catch (_: Exception) {
                // Retain the local copy and retry on the next open if the annual cache is absent.
            } finally {
                conn?.disconnect()
                done?.let { callback -> Handler(app.mainLooper).post { callback() } }
            }
        }
    }
    fun aiContext(context: Context): String {
        if (!hasCurrentYear(context)) return ""
        val y = currentYear()
        val rows = cached(context)
        val lines = mutableListOf<String>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optString("date").startsWith("$y-")) lines.add(row.optString("date") + ": " + row.optString("name"))
        }
        return if (lines.isEmpty()) "" else "\n\nINDIAN FESTIVAL CALENDAR ($y), locally cached from Workly India:\n" +
            lines.joinToString("\n") + "\nUse these dates to answer festival questions; do not invent dates."
    }
}
