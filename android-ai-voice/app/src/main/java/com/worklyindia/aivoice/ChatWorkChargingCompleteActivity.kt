package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import android.animation.ValueAnimator
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.animation.AccelerateDecelerateInterpolator
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable

class ChatWorkChargingCompleteActivity : Activity() {
    private var ambientAnimator: ValueAnimator? = null
    private val unplugReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action == ACTION_CLOSE_ON_UNPLUG) {
                // The monitor service owns audio shutdown on the unplug edge.
                // Do not send a second asynchronous ACK that could race a rapid re-plug.
                finish()
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter(ACTION_CLOSE_ON_UNPLUG)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(unplugReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(unplugReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        // OEMs can delay or drop the close broadcast. Check the live battery
        // state as a second, independent dismissal path whenever this screen resumes.
        val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = battery?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            ?: android.os.BatteryManager.BATTERY_STATUS_UNKNOWN
        val charging = plugged && status != android.os.BatteryManager.BATTERY_STATUS_DISCHARGING
        if (!charging) {
            acknowledgeAlarm()
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    override fun onDestroy() {
        ambientAnimator?.cancel()
        ambientAnimator = null
        super.onDestroy()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(unplugReceiver) }
        super.onStop()
    }

    private val darkMode: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val pageBackground: Int
        get() = if (darkMode) Color.rgb(14, 16, 19) else Color.rgb(242, 242, 239)
    private val pageText: Int
        get() = if (darkMode) Color.rgb(236, 238, 242) else Color.rgb(28, 31, 29)
    private val pageSecondary: Int
        get() = if (darkMode) Color.rgb(169, 178, 190) else Color.rgb(82, 88, 84)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        renderAlert()
    }

    private fun showOverLockScreen() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
        window.statusBarColor = pageBackground
        window.navigationBarColor = pageBackground
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (darkMode) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    private fun renderAlert() {
        val density = resources.displayMetrics.density
        fun px(value: Int) = (value * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(22), px(20), px(22), px(24))
            minimumHeight = px(560)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (darkMode) intArrayOf(Color.rgb(14, 16, 19), Color.rgb(24, 34, 39), Color.rgb(14, 16, 19))
                else intArrayOf(Color.rgb(242, 242, 239), Color.rgb(224, 235, 229), Color.rgb(242, 242, 239))
            )
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(pageBackground)
            isVerticalScrollBarEnabled = false
            addView(root, ScrollView.LayoutParams(-1, -2))
        }

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, px(24))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "ChatWork app logo"
        }
        brand.addView(logo, LinearLayout.LayoutParams(px(48), px(48)))
        brand.addView(TextView(this).apply {
            text = "ChatWork"
            textSize = 20f
            letterSpacing = 0.015f
            gravity = Gravity.CENTER
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(pageText)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8) })
        root.addView(brand)

        // Original battery ring + lightning bolt animation, with a transparent canvas.
        val icon = LottieAnimationView(this).apply {
            setAnimation(R.raw.battery_full_ring)
            repeatCount = LottieDrawable.INFINITE
            repeatMode = LottieDrawable.RESTART
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Battery fully charged animation"
            alpha = 0f
            scaleX = 0.55f
            scaleY = 0.55f
        }
        root.addView(icon, LinearLayout.LayoutParams(px(164), px(164)).apply { bottomMargin = px(28) })

        root.addView(TextView(this).apply {
            text = "100% BATTERY"
            textSize = 14f
            letterSpacing = 0.22f
            gravity = Gravity.CENTER
            setTextColor(if (darkMode) Color.rgb(125, 211, 190) else Color.rgb(20, 125, 94))
        })
        root.addView(TextView(this).apply {
            text = "Your battery is\nfully charged!"
            textSize = if (resources.configuration.screenWidthDp < 360) 25f else 29f
            gravity = Gravity.CENTER
            setTypeface(Typeface.SERIF, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, px(18), 0, px(14))
        })
        root.addView(TextView(this).apply {
            text = "Your phone has reached 100% charge. You can unplug it now to help avoid leaving it connected longer than needed."
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(pageSecondary)
            setLineSpacing(px(5).toFloat(), 1f)
            setPadding(px(3), 0, px(3), px(24))
        })

        val button = TextView(this).apply {
            text = "OK, GOT IT"
            textSize = 17f
            letterSpacing = 0.10f
            gravity = Gravity.CENTER
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 160, 125))
                cornerRadius = px(28).toFloat()
            }
            elevation = px(5).toFloat()
            setPadding(px(20), px(17), px(20), px(17))
            setOnClickListener {
                acknowledgeAlarm()
                finish()
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }
        root.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, -2))
        setContentView(scroll)
        // Subtle animated ambient glow, using the same dark/light page palette.
        val glowStart = if (darkMode) Color.rgb(14, 16, 19) else Color.rgb(242, 242, 239)
        val glowEnd = if (darkMode) Color.rgb(25, 39, 43) else Color.rgb(218, 234, 225)
        ambientAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4200
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                val tint = ArgbEvaluator().evaluate(fraction, glowStart, glowEnd) as Int
                root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(glowStart, tint, glowStart))
            }
            start()
        }

        icon.post {
            ObjectAnimator.ofPropertyValuesHolder(
                icon,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.55f, 1.08f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.55f, 1.08f, 1f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0f, 1f)
            ).apply {
                duration = 850
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            icon.playAnimation()
        }
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(420).start()
    }

    companion object {
        const val ACTION_CLOSE_ON_UNPLUG = "com.worklyindia.chatwork.ACTION_CLOSE_BATTERY_SCREEN"
    }

    private fun acknowledgeAlarm() {
        val intent = Intent(this, ChatWorkChargingMonitorService::class.java).apply {
            action = ChatWorkChargingMonitorService.ACTION_ACKNOWLEDGE
        }
        runCatching { startService(intent) }
            .onFailure { android.util.Log.e("ChatWorkCharging", "Could not stop battery alarm", it) }
    }
}
