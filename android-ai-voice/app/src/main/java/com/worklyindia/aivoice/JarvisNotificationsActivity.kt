package com.worklyindia.aivoice
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.util.Date

/** Displays locally retained notification summaries after explicit OS permission. */
class JarvisNotificationsActivity : Activity() {
    private lateinit var content: LinearLayout
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(JarvisUiStyle.dp(this@JarvisNotificationsActivity, 20), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 20), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 20), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 24)) }
        content.addView(TextView(this).apply { text = "JARVIS Notification Intelligence"; textSize = 22f })
        content.addView(TextView(this).apply {
            text = "Access is optional. Summaries stay on this phone and are not uploaded by this feature."
            setPadding(0, 12, 0, 12)
        })
        content.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Open Android Notification Access"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }), JarvisUiStyle.buttonParams(this))
        content.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Refresh notifications"; setOnClickListener { renderHistory() }
        }), JarvisUiStyle.buttonParams(this))
        content.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Clear local notification history"
            setOnClickListener {
                getSharedPreferences(JarvisNotificationListenerService.PREFS, MODE_PRIVATE)
                    .edit().remove(JarvisNotificationListenerService.KEY_ITEMS).apply()
                renderHistory()
            }
        }), JarvisUiStyle.buttonParams(this))
        setContentView(JarvisUiStyle.scrollView(this, content))
        renderHistory()
    }
    override fun onResume() { super.onResume(); if (::content.isInitialized) renderHistory() }
    private fun renderHistory() {
        while (content.childCount > 4) content.removeViewAt(4)
        val raw = getSharedPreferences(JarvisNotificationListenerService.PREFS, MODE_PRIVATE)
            .getString(JarvisNotificationListenerService.KEY_ITEMS, "[]")
        val items = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        if (items.length() == 0) {
            content.addView(TextView(this).apply {
                text = "No notification history yet. Enable access above, then wait for a new notification."
                setPadding(0, 18, 0, 0)
            })
            return
        }
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val time = DateFormat.format("dd MMM, hh:mm a", Date(item.optLong("time"))).toString()
            content.addView(TextView(this).apply {
                text = "${item.optString("app")} · $time\n${item.optString("title")}\n${item.optString("text")}"
                textSize = 15f; setPadding(JarvisUiStyle.dp(this@JarvisNotificationsActivity, 12), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 14), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 12), JarvisUiStyle.dp(this@JarvisNotificationsActivity, 14)); JarvisUiStyle.applyCardBackground(this@JarvisNotificationsActivity, this)
            })
        }
    }
}
