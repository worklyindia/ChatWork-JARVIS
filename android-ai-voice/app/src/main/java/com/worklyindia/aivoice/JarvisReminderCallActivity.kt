package com.worklyindia.aivoice

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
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
    private var answerButton: LinearLayout? = null
    private var statusView: TextView? = null
    private var playbackButton: TextView? = null
    private var fullScreenAccessHint: TextView? = null
    private val ready = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val avatarAnimations = mutableListOf<ObjectAnimator>()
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
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }

    private fun renderIncomingCall() {
        avatarAnimations.forEach { runCatching { it.cancel() } }
        avatarAnimations.clear()
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val backgroundTop = if (night) Color.rgb(12, 18, 30) else Color.rgb(224, 232, 243)
        val backgroundBottom = if (night) Color.rgb(4, 9, 18) else Color.rgb(244, 247, 251)
        val primary = if (night) Color.rgb(248, 249, 252) else Color.rgb(20, 28, 40)
        val secondary = if (night) Color.rgb(178, 188, 204) else Color.rgb(91, 103, 120)
        val surface = if (night) Color.argb(116, 255, 255, 255) else Color.argb(176, 255, 255, 255)
        val outline = if (night) Color.argb(38, 255, 255, 255) else Color.argb(120, 255, 255, 255)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(30))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(backgroundTop, if (night) Color.rgb(27, 39, 59) else Color.rgb(205, 220, 238), backgroundBottom)
            )
        }

        root.addView(TextView(this).apply {
            text = "Incoming reminder call"
            textSize = 12f
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-1, dp(38)))

        root.addView(TextView(this).apply {
            text = "JARVIS · Reminder"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(8), 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        val topSpacer = TextView(this)
        root.addView(topSpacer, LinearLayout.LayoutParams(1, 0, 0.75f))

        val avatarHalo = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = rounded(surface, dp(42), outline)
            elevation = dp(10).toFloat()
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
        val avatar = TextView(this).apply {
            text = "J"
            textSize = 48f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(91, 151, 239), Color.rgb(48, 91, 177))
            ).apply { shape = GradientDrawable.OVAL }
        }
        avatarHalo.addView(avatar, LinearLayout.LayoutParams(dp(112), dp(112)))
        root.addView(avatarHalo, LinearLayout.LayoutParams(-2, -2))
        listOf(View.SCALE_X, View.SCALE_Y).forEach { property ->
            ObjectAnimator.ofFloat(avatarHalo, property, 1f, 1.045f).apply {
                duration = 1350L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                avatarAnimations.add(this)
                start()
            }
        }

        root.addView(TextView(this).apply {
            text = "JARVIS"
            textSize = 30f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
            setPadding(0, dp(26), 0, dp(4))
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "JARVIS REMINDER"
            textSize = 11f
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(3), 0, dp(18))
        }, LinearLayout.LayoutParams(-1, -2))

        val reminderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(surface, dp(24), outline)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            elevation = dp(3).toFloat()
        }
        reminderCard.addView(TextView(this).apply {
            text = "REMINDER"
            textSize = 10f
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(-1, -2))
        reminderCard.addView(TextView(this).apply {
            text = reminderTitle
            textSize = 18f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(3))
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(reminderCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
        })

        statusView = TextView(this).apply {
            text = "Preparing reminder voice…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(14), 0, dp(4))
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2))

        fullScreenAccessHint = TextView(this).apply {
            text = "Enable full-screen reminder access"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(if (night) Color.rgb(155, 190, 255) else Color.rgb(44, 94, 174))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(surface, dp(18), outline)
            isClickable = true
            isFocusable = true
            setOnClickListener { openFullScreenAccessSettings() }
            visibility = if (needsFullScreenAccess()) View.VISIBLE else View.GONE
        }
        root.addView(fullScreenAccessHint, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
        })

        val spacer = TextView(this)
        root.addView(spacer, LinearLayout.LayoutParams(1, 0, 0.85f))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val decline = callAction("Decline", "☎", Color.rgb(218, 70, 78), outline).apply {
            setOnClickListener { rejectReminder() }
        }
        answerButton = callAction("Answer", "☎", Color.rgb(34, 157, 103), outline).apply {
            alpha = 0.48f
            isEnabled = false
            setOnClickListener { answerReminder() }
        }
        actions.addView(decline, LinearLayout.LayoutParams(0, dp(82), 1f).apply {
            marginEnd = dp(12)
        })
        actions.addView(answerButton, LinearLayout.LayoutParams(0, dp(82), 1f).apply {
            marginStart = dp(12)
        })
        root.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
        })

        root.addView(TextView(this).apply {
            text = "Tap Answer to hear your reminder"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(15), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(260L).start()
    }

    private fun needsFullScreenAccess(): Boolean =
        Build.VERSION.SDK_INT >= 34 &&
            !(getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
                .canUseFullScreenIntent()

    private fun openFullScreenAccessSettings() {
        if (Build.VERSION.SDK_INT < 34) return
        runCatching {
            startActivity(
                android.content.Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                    .setData(Uri.parse("package:$packageName"))
            )
        }.onFailure {
            statusView?.text = "Open Settings > Apps > ChatWork > Special app access."
        }
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius.toFloat()
            setStroke(dp(1), stroke)
        }

    private fun callAction(label: String, symbol: String, color: Int, stroke: Int) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            val actionCircle = HandsetGlyphView(
                this@JarvisReminderCallActivity,
                Color.WHITE,
                if (label == "Decline") 135f else 0f
            ).apply {
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(52, 255, 255, 255)),
                    GradientDrawable().apply {
                        setColor(color)
                        shape = GradientDrawable.OVAL
                        setStroke(dp(1), stroke)
                    },
                    null
                )
                elevation = dp(5).toFloat()
                contentDescription = label
            }
            addView(actionCircle, LinearLayout.LayoutParams(dp(76), dp(76)))
            addView(TextView(this@JarvisReminderCallActivity).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(if (label == "Decline") Color.rgb(232, 102, 110) else Color.rgb(78, 190, 139))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(10), 0, 0)
            }, LinearLayout.LayoutParams(-1, dp(34)))
        }

    private class HandsetGlyphView(
        context: Context,
        private val tint: Int,
        private val rotationDegrees: Float
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeWidth = 9f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            canvas.save()
            canvas.translate((width - side) / 2f, (height - side) / 2f)
            canvas.rotate(rotationDegrees, side / 2f, side / 2f)
            canvas.scale(side / 100f, side / 100f)
            val handset = Path().apply {
                moveTo(25f, 17f)
                cubicTo(18f, 19f, 15f, 28f, 20f, 39f)
                cubicTo(29f, 59f, 45f, 75f, 65f, 82f)
                cubicTo(76f, 86f, 85f, 82f, 87f, 72f)
                moveTo(25f, 17f)
                lineTo(39f, 31f)
                moveTo(65f, 82f)
                lineTo(78f, 68f)
            }
            canvas.drawPath(handset, paint)
            canvas.restore()
        }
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

    /**
     * Switch from the incoming-call surface to the connected-call surface.
     * Layout and interaction are adapted from OpenUI-Phone ActiveCallScreen;
     * this remains a local reminder session, not an Android Telecom call.
     */
    private fun renderActiveReminderCall() {
        avatarAnimations.forEach { runCatching { it.cancel() } }
        avatarAnimations.clear()
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val primary = if (night) Color.WHITE else Color.rgb(20, 28, 40)
        val secondary = if (night) Color.rgb(190, 200, 216) else Color.rgb(91, 103, 120)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (night) intArrayOf(Color.rgb(30, 31, 48), Color.rgb(15, 18, 29), Color.rgb(8, 11, 19))
                else intArrayOf(Color.rgb(222, 231, 244), Color.rgb(237, 241, 248), Color.rgb(250, 251, 253))
            )
        }
        root.addView(TextView(this).apply {
            text = "JARVIS  ·  REMINDER CALL"
            textSize = 12f
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(-1, dp(34)))

        statusView = TextView(this).apply {
            text = "Connected · Playing reminder"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "JARVIS"
            textSize = 32f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
            setPadding(0, dp(20), 0, dp(5))
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Reminder in progress"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(-1, -2))

        val avatar = TextView(this).apply {
            text = "J"
            textSize = 52f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(91, 151, 239), Color.rgb(48, 91, 177))
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(10).toFloat()
        }
        root.addView(avatar, LinearLayout.LayoutParams(dp(124), dp(124)).apply {
            topMargin = dp(34)
            bottomMargin = dp(26)
        })

        val reminderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(
                if (night) Color.argb(42, 255, 255, 255) else Color.argb(170, 255, 255, 255),
                dp(22),
                if (night) Color.argb(38, 255, 255, 255) else Color.argb(110, 60, 75, 95)
            )
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        reminderCard.addView(TextView(this).apply {
            text = "REMINDER"
            textSize = 10f
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            setTextColor(secondary)
        }, LinearLayout.LayoutParams(-1, -2))
        reminderCard.addView(TextView(this).apply {
            text = reminderTitle
            textSize = 18f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
            setPadding(0, dp(8), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(reminderCard, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "Audio is playing"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(18), 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        playbackButton = TextView(this).apply {
            text = "Ⅱ"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(primary)
            background = GradientDrawable().apply {
                setColor(if (night) Color.argb(62, 255, 255, 255) else Color.argb(190, 255, 255, 255))
                shape = GradientDrawable.OVAL
            }
            /* One UI-style circular playback control */
            val unusedShape = rounded(
                if (night) Color.argb(46, 255, 255, 255) else Color.argb(170, 255, 255, 255),
                dp(20),
                if (night) Color.argb(40, 255, 255, 255) else Color.argb(100, 60, 75, 95)
            )
            setOnClickListener {
                val current = player ?: return@setOnClickListener
                if (current.isPlaying) {
                    current.pause()
                    text = "▶"
                    statusView?.text = "Connected · Paused"
                } else {
                    current.start()
                    text = "Ⅱ\nPause"
                    statusView?.text = "Connected · Playing reminder"
                }
            }
        }
        controls.addView(playbackButton, LinearLayout.LayoutParams(dp(72), dp(72)))
        root.addView(controls, LinearLayout.LayoutParams(-1, dp(82)).apply {
            topMargin = dp(12)
        })

        val end = TextView(this).apply {
            text = "☎"
            textSize = 27f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            rotation = 135f
            background = GradientDrawable().apply {
                setColor(Color.rgb(211, 63, 74))
                shape = GradientDrawable.OVAL
            }
            elevation = dp(5).toFloat()
            setOnClickListener { finishCall() }
        }
        root.addView(end, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
            topMargin = dp(18)
        })
        root.addView(TextView(this).apply {
            text = "End reminder"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(6), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(220L).start()
    }

    private fun answerReminder() {
        if (!ready.get() || finished.get()) return
        answerButton?.isEnabled = false
        renderActiveReminderCall()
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
            finishCall()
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
        avatarAnimations.forEach { runCatching { it.cancel() } }
        avatarAnimations.clear()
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
