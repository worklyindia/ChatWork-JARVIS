package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Local-only controls for ChatWork battery monitoring and charging alerts. */
class BatteryProtectionActivity : Activity() {
    private var dark = false
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = if (dark) 0xFF171A1F.toInt() else 0xFFFFFFFF.toInt()
    private val primary get() = if (dark) 0xFFECEEF2.toInt() else 0xFF171816.toInt()
    private val secondary get() = if (dark) 0xFF9BA3AF.toInt() else 0xFF5F605A.toInt()
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(true)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); clipToPadding = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(30))
            setBackgroundColor(bg)
        }
        scroll.addView(content)
        setContentView(scroll)
        render()
    }

    override fun onResume() { super.onResume(); if (::content.isInitialized) render() }

    private fun render() {
        content.removeAllViews()
        val prefs = getSharedPreferences(ChatWorkChargingMonitorService.PREFS, MODE_PRIVATE)
        val enabled = prefs.getBoolean(ChatWorkChargingMonitorService.KEY_MONITOR_ENABLED, true)
        val sticky = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val percent = if (level >= 0) level * 100 / scale else -1
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = plugged && status != BatteryManager.BATTERY_STATUS_DISCHARGING

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(primary)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(46), dp(48)))
        header.addView(label("Battery Protection", 21, primary, true), LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)

        val master = card()
        addSwitch(master, "Battery Protection", "", enabled) { checked ->
            prefs.edit().putBoolean(ChatWorkChargingMonitorService.KEY_MONITOR_ENABLED, checked).commit()
            if (checked) {
                val service = Intent(this, ChatWorkChargingMonitorService::class.java).setAction(ChatWorkChargingMonitorService.ACTION_START)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service) else startService(service)
                } catch (_: Exception) {
                    Toast.makeText(this, "Android could not start battery monitoring. Check notification permission.", Toast.LENGTH_LONG).show()
                }
            } else {
                startService(Intent(this, ChatWorkChargingMonitorService::class.java).setAction(ChatWorkChargingMonitorService.ACTION_STOP))
            }
            render()
        }
        master.addView(label(
            (if (charging) "Charging" else "On battery") + if (percent in 0..100) " $percent%" else "",
            14, if (charging) 0xFF22A06B.toInt() else secondary, true
        ))
        content.addView(master, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val alerts = card()
        alerts.addView(label("Charging alerts", 16, primary, true))
        addSwitch(alerts, "Charging Start Alert", "", prefs.getBoolean(ChatWorkChargingMonitorService.KEY_START_ALERT_ENABLED, true)) {
            prefs.edit().putBoolean(ChatWorkChargingMonitorService.KEY_START_ALERT_ENABLED, it).apply()
            notifySettingsChanged()
            render()
        }
        addDivider(alerts)
        addSwitch(alerts, "Charger Disconnect Alert", "", prefs.getBoolean(ChatWorkChargingMonitorService.KEY_DISCONNECT_ALERT_ENABLED, true)) {
            prefs.edit().putBoolean(ChatWorkChargingMonitorService.KEY_DISCONNECT_ALERT_ENABLED, it).apply()
            notifySettingsChanged()
            render()
        }
        addDivider(alerts)
        addSwitch(alerts, "100% Battery Alert", "", prefs.getBoolean(ChatWorkChargingMonitorService.KEY_FULL_ALERT_ENABLED, true)) {
            prefs.edit().putBoolean(ChatWorkChargingMonitorService.KEY_FULL_ALERT_ENABLED, it).apply()
            notifySettingsChanged()
            render()
        }
        content.addView(alerts)
    }

    private fun notifySettingsChanged() {
        val service = Intent(this, ChatWorkChargingMonitorService::class.java).setAction(ChatWorkChargingMonitorService.ACTION_SETTINGS_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service) else startService(service)
        } catch (_: Exception) { }
    }

    private fun addSwitch(parent: LinearLayout, title: String, detail: String, checked: Boolean, changed: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(11), dp(2), dp(11))
        }
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(label(title, 15, primary, true))
        if (detail.isNotBlank()) textColumn.addView(label(detail, 12, secondary, false))
        row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
        val state = TextView(this).apply {
            text = if (checked) "ON" else "OFF"
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            minWidth = dp(44)
            minHeight = dp(44)
            setPadding(dp(4), 0, dp(4), 0)
            setTextColor(if (checked) (if (dark) 0xFF7DD3FC.toInt() else 0xFF1879B8.toInt()) else secondary)
            contentDescription = title + if (checked) ", ON" else ", OFF"
        }
        row.addView(state, LinearLayout.LayoutParams(-2, -2))
        row.setOnClickListener { changed(!checked) }
        state.setOnClickListener { changed(!checked) }
        parent.addView(row)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = rounded(surface, if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt(), 18)
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(5), 0, dp(5))
    }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1)))
    }

    private fun rounded(color: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); setStroke(dp(1), stroke); cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
