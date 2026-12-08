package com.worklyindia.aivoice.openuiphone.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.net.Uri
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.worklyindia.aivoice.R
import kotlin.math.roundToInt

/**
 * Floating call card ("island") drawn as a system overlay window.
 *
 * - RINGING: name/number + answer/decline round buttons.
 * - ACTIVE: name + duration + speaker / mute / end-call round buttons. The card
 *   stays on screen until the user taps it (that opens the full in-call UI) or
 *   the call ends, so the user never has to leave the current app.
 *
 * Requires SYSTEM_ALERT_WINDOW; the caller falls back to a notification when the
 * permission is missing.
 */
object IncomingCallOverlay {
  private enum class Mode { HIDDEN, RINGING, ACTIVE }

  private var windowManager: WindowManager? = null
  private var container: FrameLayout? = null
  private var params: WindowManager.LayoutParams? = null
  private var card: LinearLayout? = null
  private var avatar: TextView? = null
  private var avatarImage: ImageView? = null
  private var title: TextView? = null
  private var subtitle: TextView? = null
  private var buttons: LinearLayout? = null

  private var mode = Mode.HIDDEN
  private var cachedMuted = false
  private var cachedSpeaker = false

  fun canOverlay(context: Context): Boolean = try {
    Settings.canDrawOverlays(context.applicationContext)
  } catch (_: Exception) {
    false
  }

  fun isVisible(): Boolean = container != null

  fun showRinging(context: Context, state: ActiveCallState): Boolean {
    if (AppVisibility.isForeground) return false
    if (!canOverlay(context)) return false
    if (!ensureWindow(context)) return false

    val ctx = context.applicationContext
    val density = ctx.resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density).roundToInt()

    title?.text = state.name.ifBlank { state.number }
    subtitle?.text = if (state.name.isNotBlank() && state.name != state.number) state.number else "Incoming call"
    renderAvatar(ctx, state)
    avatar?.text = initials(state.name.ifBlank { state.number })

    if (mode != Mode.RINGING) {
      mode = Mode.RINGING
      buttons?.removeAllViews()
      buttons?.addView(
        roundButton(ctx, R.drawable.ic_call_decline, "#FF453A", "Decline", ::dp) {
          InCallManager.rejectCall()
          hide()
        },
        LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) }
      )
      buttons?.addView(
        roundButton(ctx, R.drawable.ic_call_answer, "#34C759", "Answer", ::dp) {
          InCallManager.answerCall()
        },
        LinearLayout.LayoutParams(dp(44), dp(44))
      )
    }
    return true
  }

  fun showActive(context: Context, state: ActiveCallState): Boolean {
    if (!canOverlay(context)) return false
    if (!ensureWindow(context)) return false

    val ctx = context.applicationContext
    val density = ctx.resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density).roundToInt()

    title?.text = state.name.ifBlank { state.number }
    subtitle?.text = durationText(state)
    renderAvatar(ctx, state)
    avatar?.text = initials(state.name.ifBlank { state.number })

    if (mode != Mode.ACTIVE || cachedMuted != state.isMuted || cachedSpeaker != state.isSpeakerOn) {
      mode = Mode.ACTIVE
      cachedMuted = state.isMuted
      cachedSpeaker = state.isSpeakerOn
      buttons?.removeAllViews()
      buttons?.addView(
        roundButton(
          ctx,
          if (state.isSpeakerOn) R.drawable.ic_volume_up else R.drawable.ic_volume_off,
          if (state.isSpeakerOn) "#2E7D32" else "#26FFFFFF",
          "Speaker",
          ::dp
        ) { InCallManager.toggleSpeaker() },
        LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(6) }
      )
      buttons?.addView(
        roundButton(
          ctx,
          if (state.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
          if (state.isMuted) "#8E2A2A" else "#26FFFFFF",
          "Microphone",
          ::dp
        ) { InCallManager.toggleMute() },
        LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(6) }
      )
      buttons?.addView(
        roundButton(ctx, R.drawable.ic_call_decline, "#FF453A", "End call", ::dp) {
          InCallManager.endCall()
          hide()
        },
        LinearLayout.LayoutParams(dp(42), dp(42))
      )
    }
    return true
  }

  /** Lightweight refresh (duration ticking, mute/speaker changes). */
  fun update(state: ActiveCallState) {
    if (container == null) return
    if (mode != Mode.ACTIVE && mode != Mode.RINGING) return
    title?.text = state.name.ifBlank { state.number }
    renderAvatar(container?.context ?: return, state)
    subtitle?.text = if (mode == Mode.RINGING) {
      if (state.name.isNotBlank() && state.name != state.number) state.number else "Incoming call"
    } else {
      durationText(state)
    }
    if (mode == Mode.ACTIVE && (cachedMuted != state.isMuted || cachedSpeaker != state.isSpeakerOn)) {
      // re-render buttons in place
      val ctx = container?.context ?: return
      showActive(ctx, state)
    }
  }

  fun hide() {
    val view = container ?: return
    val wm = windowManager
    container = null
    windowManager = null
    params = null
    card = null
    avatar = null
    avatarImage = null
    title = null
    subtitle = null
    buttons = null
    mode = Mode.HIDDEN
    try {
      view.animate().cancel()
      view.animate()
        .translationY(-view.height.toFloat() - 40f)
        .alpha(0f)
        .setDuration(180)
        .withEndAction {
          try {
            wm?.removeView(view)
          } catch (_: Exception) {}
        }
        .start()
    } catch (_: Exception) {
      try {
        wm?.removeView(view)
      } catch (_: Exception) {}
    }
  }

  private fun ensureWindow(context: Context): Boolean {
    if (container != null) return true
    return try {
      val ctx = context.applicationContext
      val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
      val density = ctx.resources.displayMetrics.density
      fun dp(value: Int): Int = (value * density).roundToInt()

      val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(9), dp(10), dp(9))
        background = GradientDrawable().apply {
          cornerRadius = dp(26).toFloat()
          setColor(Color.parseColor("#F21E1E2C"))
          setStroke(dp(1), Color.parseColor("#26FFFFFF"))
        }
        elevation = dp(14).toFloat()
        setOnClickListener { openDialer(ctx) }
      }

      val avatarFrame = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
          shape = GradientDrawable.OVAL
          setColor(Color.parseColor("#33FFFFFF"))
        }
        clipToOutline = true
      }
      val avatarImage = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = View.GONE
      }
      avatarFrame.addView(avatarImage, FrameLayout.LayoutParams(dp(46), dp(46)))
      val avatar = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
      }
      avatarFrame.addView(avatar, FrameLayout.LayoutParams(dp(46), dp(46)))
      card.addView(avatarFrame, LinearLayout.LayoutParams(dp(46), dp(46)))

      val texts = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), 0, dp(8), 0)
      }
      val title = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
      }
      val subtitle = TextView(ctx).apply {
        setTextColor(Color.parseColor("#B3FFFFFF"))
        textSize = 12f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
      }
      texts.addView(title)
      texts.addView(subtitle)
      card.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

      val buttons = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
      }
      card.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

      val root = FrameLayout(ctx).apply {
        setPadding(dp(10), 0, dp(10), 0)
        addView(
          card,
          FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
          )
        )
      }

      val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
      }

      val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        android.graphics.PixelFormat.TRANSLUCENT
      ).apply {
        gravity = Gravity.TOP
        y = statusBarHeight(ctx) + dp(6)
      }

      windowManager = wm
      this.container = root
      this.card = card
      this.avatar = avatar
      this.avatarImage = avatarImage
      this.title = title
      this.subtitle = subtitle
      this.buttons = buttons
      this.params = lp

      wm.addView(root, lp)

      root.translationY = -dp(140).toFloat()
      root.alpha = 0f
      root.animate()
        .translationY(0f)
        .alpha(1f)
        .setDuration(260)
        .setInterpolator(android.view.animation.OvershootInterpolator(0.9f))
        .start()

      true
    } catch (_: Exception) {
      hide()
      false
    }
  }

  private fun roundButton(
    context: Context,
    iconRes: Int,
    color: String,
    description: String,
    dp: (Int) -> Int,
    onClick: () -> Unit
  ): ImageButton {
    return ImageButton(context).apply {
      setImageResource(iconRes)
      scaleType = ImageView.ScaleType.CENTER_INSIDE
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor(color))
      }
      setPadding(dp(11), dp(11), dp(11), dp(11))
      contentDescription = description
      setOnClickListener { onClick() }
    }
  }

  private fun renderAvatar(context: Context, state: ActiveCallState) {
    val image = avatarImage ?: return
    val fallback = avatar ?: return
    val photo = state.photoUri?.takeIf { it.isNotBlank() }
    if (photo != null) {
      try {
        image.setImageURI(Uri.parse(photo))
        if (image.drawable != null) {
          image.visibility = View.VISIBLE
          fallback.visibility = View.GONE
          return
        }
      } catch (_: Exception) {}
    }
    image.setImageDrawable(null)
    image.visibility = View.GONE
    fallback.visibility = View.VISIBLE
    fallback.text = initials(state.name.ifBlank { state.number })
  }

  private fun durationText(state: ActiveCallState): String {
    val minutes = state.durationSeconds / 60
    val seconds = state.durationSeconds % 60
    return String.format("%02d:%02d", minutes, seconds)
  }

  private fun initials(value: String): String {
    val parts = value.trim().split(" ").filter { it.isNotBlank() }
    val result = parts.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")
    return result.ifBlank { "#" }
  }

  private fun openDialer(context: Context) {
    hide()
    try {
      val intent = Intent(context, com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity::class.java).apply {
        action = "ACTION_INCOMING_CALL"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      }
      context.startActivity(intent)
    } catch (_: Exception) {}
  }

  private fun statusBarHeight(context: Context): Int {
    val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
    return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
  }
}
