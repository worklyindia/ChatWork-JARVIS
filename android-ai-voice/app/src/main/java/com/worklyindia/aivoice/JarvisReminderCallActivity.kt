package com.worklyindia.aivoice

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Samsung One UI-inspired incoming reminder call. This is a reminder, not a SIM call. */
class JarvisReminderCallActivity : Activity() {
    private var tts: TextToSpeech? = null
    private var player: MediaPlayer? = null
    private var preparedAudio: File? = null
    private var answerButton: TextView? = null
    private var statusView: TextView? = null
    private val ready = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private var reminderId = 0
    private var reminderTitle = "Your reminder"
    private var autoAnswerWhenReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reminderId = intent.getIntExtra(EXTRA_ID, 0)
        reminderTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "Your reminder"
        autoAnswerWhenReady = intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false)
        if (intent.getBooleanExtra(EXTRA_REJECT, false)) {
            rejectReminder()
            return
        }
        showOverLockScreen()
        renderIncomingCall()
        prepareReminderAudio()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reminderId = intent.getIntExtra(EXTRA_ID, reminderId)
        reminderTitle = intent.getStringExtra(EXTRA_TITLE) ?: reminderTitle
        autoAnswerWhenReady = intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false)
        if (intent.getBooleanExtra(EXTRA_REJECT, false)) {
            rejectReminder()
            return
        }
        renderIncomingCall()
        prepareReminderAudio()
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(8, 17, 34)
        window.navigationBarColor = Color.rgb(8, 17, 34)
    }

    private fun renderIncomingCall() {
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val navy = if (night) Color.rgb(7, 16, 32) else Color.rgb(241, 246, 252)
        val primary = if (night) Color.WHITE else Color.rgb(19, 35, 54)
        val secondary = if (night) Color.rgb(177, 194, 214) else Color.rgb(93, 111, 132)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(30), dp(28), dp(34))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (night) intArrayOf(navy, Color.rgb(15, 39, 68), Color.rgb(6, 18, 36))
                else intArrayOf(navy, Color.rgb(225, 236, 249), Color.rgb(245, 248, 252))
            )
        }
        root.addView(TextView(this).apply {
            text = "CHATWORK  ·  JARVIS"
            textSize = 12f
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-1, dp(36)))

        val spacerTop = TextView(this)
        root.addView(spacerTop, LinearLayout.LayoutParams(1, 0, 0.9f))

        val avatar = TextView(this).apply {
            text = "J"
            textSize = 48f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(77, 142, 245), Color.rgb(47, 83, 176))
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(12).toFloat()
        }
        root.addView(avatar, LinearLayout.LayoutParams(dp(116), dp(116)))

        root.addView(TextView(this).apply {
            text = "JARVIS Reminder"
            textSize = 29f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(primary)
            setPadding(0, dp(25), 0, dp(7))
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "INCOMING REMINDER"
            textSize = 12f
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = reminderTitle
            textSize = 19f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), dp(20), dp(8), dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        statusView = TextView(this).apply {
            text = "Preparing reminder voice…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(8), 0, dp(12))
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "Answer to hear your reminder"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(8), 0, dp(22))
        }, LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val reject = actionButton("×", Color.rgb(220, 62, 73))
        reject.setOnClickListener { rejectReminder() }
        answerButton = actionButton("☎", Color.rgb(25, 166, 104)).apply {
            alpha = 0.48f
            isEnabled = false
            setOnClickListener { answerReminder() }
        }
        actions.addView(reject, LinearLayout.LayoutParams(dp(76), dp(76)).apply { marginEnd = dp(54) })
        actions.addView(answerButton, LinearLayout.LayoutParams(dp(76), dp(76)))
        root.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val actionLabels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actionLabels.addView(TextView(this).apply {
            text = "Decline"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(dp(76), -2).apply { marginEnd = dp(54) })
        actionLabels.addView(TextView(this).apply {
            text = "Answer"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(dp(76), -2))
        root.addView(actionLabels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val bottomSpacer = TextView(this)
        root.addView(bottomSpacer, LinearLayout.LayoutParams(1, 0, 0.7f))
        setContentView(root)
    }

    private fun prepareReminderAudio() {
        ready.set(false)
        answerButton?.isEnabled = false
        answerButton?.alpha = 0.48f
        val speech = "Boss, yaad dila raha hoon. $reminderTitle"
        val file = File(cacheDir, "jarvis-reminder-$reminderId.wav")
        preparedAudio?.takeIf { it != file }?.delete()
        preparedAudio = file
        tts?.shutdown()
        tts = TextToSpeech(this) { result ->
            if (result != TextToSpeech.SUCCESS) {
                runOnUiThread { statusView?.text = "Voice unavailable. Tap again to retry." }
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            engine.language = Locale.forLanguageTag("hi-IN")
            engine.setSpeechRate(0.96f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    runOnUiThread {
                        if (!isFinishing && file.exists() && file.length() > 0L) {
                            ready.set(true)
                            answerButton?.isEnabled = true
                            answerButton?.alpha = 1f
                            statusView?.text = "Voice ready"
                            if (autoAnswerWhenReady) answerReminder()
                        } else statusView?.text = "Could not prepare reminder audio."
                    }
                }
                @Deprecated("Deprecated by Android")
                override fun onError(utteranceId: String?) {
                    runOnUiThread { statusView?.text = "Could not prepare reminder audio." }
                }
                override fun onError(utteranceId: String?, errorCode: Int) = onError(utteranceId)
            })
            val params = Bundle()
            val synthResult = engine.synthesizeToFile(speech, params, file, "jarvis-reminder-$reminderId")
            if (synthResult == TextToSpeech.ERROR) {
                runOnUiThread { statusView?.text = "Could not prepare reminder audio." }
            }
        }
    }

    private fun answerReminder() {
        if (!ready.get() || finished.get()) return
        answerButton?.isEnabled = false
        statusView?.text = "JARVIS is reminding you…"
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(preparedAudio!!.absolutePath)
                setOnCompletionListener { finishCall() }
                setOnErrorListener { _, _, _ -> finishCall(); true }
                prepare()
                start()
            }
        }.onFailure {
            statusView?.text = "Audio playback failed."
            answerButton?.isEnabled = true
        }
    }

    private fun rejectReminder() {
        if (!finished.compareAndSet(false, true)) return
        (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
            .cancel(reminderId)
        finish()
    }

    private fun finishCall() {
        if (!finished.compareAndSet(false, true)) return
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
            .cancel(reminderId)
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun actionButton(label: String, color: Int) = TextView(this).apply {
        text = label
        textSize = 32f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(color)
            shape = GradientDrawable.OVAL
        }
        elevation = dp(5).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated by Android")
    override fun onBackPressed() {
        rejectReminder()
    }

    override fun onDestroy() {
        runCatching { player?.release() }
        player = null
        runCatching { tts?.shutdown() }
        preparedAudio?.delete()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "jarvis_reminder_id"
        const val EXTRA_TITLE = "jarvis_reminder_title"
        const val EXTRA_AUTO_ANSWER = "jarvis_reminder_auto_answer"
        const val EXTRA_REJECT = "jarvis_reminder_reject"
    }
}
