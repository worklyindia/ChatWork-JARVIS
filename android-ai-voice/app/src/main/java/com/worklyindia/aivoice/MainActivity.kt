package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.airbnb.lottie.LottieAnimationView

/** ChatWork Home screen with the bundled JARVIS Lottie animation. */
class MainActivity : Activity() {
    private var dark = false
    private var signalAnimationView: LottieAnimationView? = null
    private var voicePreviewView: TextView? = null
    private var voicePreviewReceiverRegistered = false
    private val voicePreviewReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            renderVoicePreview()
        }
    }
    private val bg get() = if (dark) 0xFF0B1220.toInt() else 0xFFF4F7FF.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (SecureDeviceTokenStore.read(this).isNullOrBlank()) {
            startActivity(Intent(this, WorklyAccountActivity::class.java))
            finish()
            return
        }

        // Register this installation's push token after the owner device is paired.
        // One-time privacy migration: older builds registered a relay worker and FCM token
        // automatically after sign-in. New builds require explicit opt-in, so revoke old
        // worker availability and push registration before any relay can be enabled.
        val relayPrefs = getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE)
        if (!relayPrefs.getBoolean(VoiceRelayService.RELAY_PRIVACY_MIGRATION_KEY, false) &&
            !relayPrefs.getBoolean(VoiceRelayService.RELAY_ENABLED_KEY, false)
        ) {
            relayPrefs.edit().putBoolean(VoiceRelayService.RELAY_PRIVACY_MIGRATION_KEY, true).apply()
            val pairedDeviceToken = SecureDeviceTokenStore.read(this)
            if (!pairedDeviceToken.isNullOrBlank()) Thread({
                runCatching { VoiceRelayApi.setWorkerState(pairedDeviceToken, false, org.json.JSONArray()) }
                runCatching { VoiceRelayApi.unregisterFcmToken(pairedDeviceToken) }
            }, "ChatWork-relay-privacy-migration").start()
        }

        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bg)
        }

        root.addView(TextView(this).apply {
            text = "JARVIS"; textSize = 18f; gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFFFFFFFF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(dp(12), dp(12), dp(12), dp(12))
            isClickable = true; isFocusable = true
            setOnClickListener { startActivity(Intent(this@MainActivity, JarvisSetupActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(58)))
        // Live JARVIS transcript: shows the exact recognized command until a reply arrives.
        val voicePreview = TextView(this).apply {
            textSize = 14f
            setTextColor(if (dark) 0xFFEAF2FF.toInt() else 0xFF17324F.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxLines = 5
            visibility = android.view.View.GONE
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (dark) 0xFF172B43.toInt() else 0xFFE7F1FF.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), if (dark) 0xFF345477.toInt() else 0xFFB9D4F5.toInt())
            }
            contentDescription = "Live JARVIS voice input and AI reply"
        }
        voicePreviewView = voicePreview
        root.addView(voicePreview, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(4), dp(16), dp(8))
        })

        // Center animation occupies the free space between system bars and bottom action.
        val signalAnimation = LottieAnimationView(this).apply {
            setAnimation("AI_Chatwork_Jarvis_3D_GIF_v5.json")
            repeatCount = com.airbnb.lottie.LottieDrawable.INFINITE
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(18), dp(12), dp(18), dp(12))
            contentDescription = "ChatWork JARVIS 3D animated home graphic"
        }
        signalAnimationView = signalAnimation
        root.addView(signalAnimation, LinearLayout.LayoutParams(-1, 0, 1f))

        root.addView(TextView(this).apply {
            text = "ChatWork"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFFFFFFFF.toInt() else 0xFF142033.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(4))
            contentDescription = "ChatWork"
        }, LinearLayout.LayoutParams(-1, dp(44)))
 
        root.addView(TextView(this).apply {
            text = "AI Chat · Voice Test"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFFFFFFFF.toInt() else 0xFF1769C2.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (dark) 0xFF1B3555.toInt() else 0xFFE3F0FF.toInt())
                cornerRadius = dp(14).toFloat()
            }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, OfflineAiChatActivity::class.java)
                    .putExtra(OfflineAiChatActivity.EXTRA_VOICE_TEST_MODE, true))
            }
        }, LinearLayout.LayoutParams(-1, dp(64)).apply {
            setMargins(dp(16), dp(8), dp(16), dp(8))
        })

        root.addView(TextView(this).apply {
            text = "Text To Voice"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF7EA7FF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            background = null
            setOnClickListener {
                startActivity(Intent(this@MainActivity, TextToVoiceActivity::class.java))
            }
        }, LinearLayout.LayoutParams(-1, dp(58)))

        root.addView(TextView(this).apply {
            text = "Voice To Text"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF7EA7FF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            background = null
            setOnClickListener { startActivity(Intent(this@MainActivity, VoiceToTextActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(58)))

        root.addView(TextView(this).apply {
            text = "ChatWork Assistant Tools"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF7EA7FF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            background = null
            setOnClickListener {
                startActivity(Intent(this@MainActivity, AssistantToolsActivity::class.java))
            }
        }, LinearLayout.LayoutParams(-1, dp(58)))

        root.addView(TextView(this).apply {
            text = "AI Model Downloads"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF7EA7FF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            isClickable = true
            isFocusable = true
            background = null
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SpeechDownloadsActivity::class.java))
            }
        }, LinearLayout.LayoutParams(-1, dp(72)))

        root.addView(TextView(this).apply {
            text = "ChatWork Data Collection"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFF7EA7FF.toInt() else 0xFF2878F0.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            background = null
            setOnClickListener {
                startActivity(Intent(this@MainActivity, DataCollectionActivity::class.java))
            }
        }, LinearLayout.LayoutParams(-1, dp(64)))

        root.addView(TextView(this).apply {
            text = "Minimize JARVIS · Picture-in-Picture"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(if (dark) 0xFFB8D4FF.toInt() else 0xFF1769C2.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { enterJarvisPictureInPicture() }
        }, LinearLayout.LayoutParams(-1, dp(48)))

        setContentView(root)
        signalAnimation.playAnimation()
        // Direct-channel update notices open the official download in the browser.
        // The app never requests permission to silently install another APK.
        if (BuildConfig.FLAVOR == "direct") {
            ChatWorkAppUpdater(this).checkForUpdate()
        }
        // Ask for notifications at first launch on Android 13+.
        // Microphone permission is requested only when the user taps Start Speaking.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun enterJarvisPictureInPicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            android.widget.Toast.makeText(this, "Picture-in-picture is not supported on this device.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        runCatching {
            val params = android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational(9, 16))
                .build()
            enterPictureInPictureMode(params)
        }.onFailure {
            android.widget.Toast.makeText(this, "Android did not allow JARVIS PiP. Check ChatWork App Info > Picture-in-picture.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        signalAnimationView?.resumeAnimation()
        registerVoicePreviewReceiver()
        renderVoicePreview()
    }

    override fun onPause() {
        signalAnimationView?.pauseAnimation()
        if (voicePreviewReceiverRegistered) {
            runCatching { unregisterReceiver(voicePreviewReceiver) }
            voicePreviewReceiverRegistered = false
        }
        super.onPause()
    }

    private fun registerVoicePreviewReceiver() {
        if (voicePreviewReceiverRegistered) return
        val filter = android.content.IntentFilter(WakeWordAssistantService.ACTION_VOICE_PREVIEW_UPDATED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(voicePreviewReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(voicePreviewReceiver, filter)
        }
        voicePreviewReceiverRegistered = true
    }

    private fun renderVoicePreview() {
        val view = voicePreviewView ?: return
        val prefs = getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE)
        val stage = prefs.getString(WakeWordAssistantService.KEY_VOICE_PREVIEW_STAGE, "").orEmpty()
        val content = prefs.getString(WakeWordAssistantService.KEY_VOICE_PREVIEW_TEXT, "").orEmpty()
        if (stage.isBlank() || content.isBlank()) {
            view.visibility = android.view.View.GONE
            view.text = ""
            return
        }
        view.text = (if (stage == "INPUT") "🎙 Aapne bola · AI input\n" else "🤖 JARVIS reply\n") + content
        view.visibility = android.view.View.VISIBLE
    }

    override fun onDestroy() {
        signalAnimationView?.cancelAnimation()
        signalAnimationView = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 2101
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

