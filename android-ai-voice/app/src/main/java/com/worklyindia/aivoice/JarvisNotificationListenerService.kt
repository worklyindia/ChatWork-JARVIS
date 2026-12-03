package com.worklyindia.aivoice
import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/** Optional notification reader. Content is retained locally and never uploaded here. */
class JarvisNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        runCatching {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            val old = JSONArray(prefs.getString(KEY_ITEMS, "[]"))
            val next = JSONArray()
            next.put(JSONObject().put("app", appLabel(sbn.packageName)).put("package", sbn.packageName)
                .put("title", title.take(300)).put("text", text.take(1200)).put("time", sbn.postTime))
            for (i in 0 until minOf(old.length(), 49)) next.put(old.getJSONObject(i))
            prefs.edit().putString(KEY_ITEMS, next.toString()).apply()
        }
    }
    private fun appLabel(name: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString()
    }.getOrDefault(name)
    companion object {
        const val PREFS = "jarvis_notification_history"
        const val KEY_ITEMS = "items"
    }
}
