package com.worklyindia.aivoice

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.widget.TextView

/** ChatWork Home screen with the bundled JARVIS Lottie animation. */
class MainActivity : ComponentActivity() {
    private var dark = false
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

        // Open directly into AI chat instead of showing the separate Home dashboard.
        startActivity(Intent(this, OfflineAiChatActivity::class.java))
        finish()
        return

        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)

        setContent {
            ChatWorkHomeScreen(
                dark = dark,
                onOpenChat = {
                    startActivity(Intent(this@MainActivity, OfflineAiChatActivity::class.java)
                        .putExtra(OfflineAiChatActivity.EXTRA_VOICE_TEST_MODE, true))
                },
                onOpenSetup = { startActivity(Intent(this@MainActivity, JarvisSetupActivity::class.java)) },
                onOpenVoiceToText = { startActivity(Intent(this@MainActivity, VoiceToTextActivity::class.java)) },
                onOpenTextToVoice = { startActivity(Intent(this@MainActivity, TextToVoiceActivity::class.java)) },
                onOpenVideoToAudio = { startActivity(Intent(this@MainActivity, VideoToAudioActivity::class.java)) },
                onOpenMemory = { startActivity(Intent(this@MainActivity, AssistantToolsActivity::class.java).putExtra("jarvis_page", "memory")) },
                onOpenRoles = { startActivity(Intent(this@MainActivity, AssistantToolsActivity::class.java).putExtra("jarvis_page", "roles")) },
                onOpenPermissions = { startActivity(Intent(this@MainActivity, JarvisPermissionSetupActivity::class.java)) },
                onOpenDownloads = { startActivity(Intent(this@MainActivity, SpeechDownloadsActivity::class.java)) },
                onOpenData = { startActivity(Intent(this@MainActivity, DataCollectionActivity::class.java)) },
                onOpenVision = { startActivity(Intent(this@MainActivity, JarvisAiVisionActivity::class.java)) },
                onOpenControl = { startActivity(Intent(this@MainActivity, JarvisControlCenterActivity::class.java)) },
                onOpenAgentTeam = { startActivity(Intent(this@MainActivity, JarvisAgentTeamActivity::class.java)) },
                onOpenTeamMeeting = { startActivity(Intent(this@MainActivity, JarvisTeamMeetingActivity::class.java)) },
                onOpenMcp = { startActivity(Intent(this@MainActivity, JarvisMcpSettingsActivity::class.java)) },
                onOpenApi = { startActivity(Intent(this@MainActivity, JarvisApiManagerActivity::class.java)) },
                onOpenPiP = { enterJarvisPictureInPicture() },
            )
        }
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
        registerVoicePreviewReceiver()
        renderVoicePreview()
    }

    override fun onPause() {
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
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 2101
    }

}

