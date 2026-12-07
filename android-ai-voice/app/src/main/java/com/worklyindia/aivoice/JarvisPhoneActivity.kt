package com.worklyindia.aivoice

import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

/** Default-dialer surface backed by Android Telecom for real SIM calls. */
class JarvisPhoneActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var subtitle: TextView
    private lateinit var number: TextView
    private lateinit var actions: LinearLayout
    private var currentNumber = ""
    private var pendingDialNumber = ""
    private var currentState = Call.STATE_DISCONNECTED
    private var incoming = false
    private var muted = false
    private var speaker = false
    private var held = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != JarvisInCallService.ACTION_CALL_CHANGED) return
            currentState = intent.getIntExtra(JarvisInCallService.EXTRA_STATE, Call.STATE_DISCONNECTED)
            currentNumber = intent.getStringExtra(JarvisInCallService.EXTRA_NUMBER).orEmpty()
            incoming = intent.getBooleanExtra(JarvisInCallService.EXTRA_INCOMING, false)
            render()
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.rgb(13, 18, 29)
        window.navigationBarColor = Color.rgb(13, 18, 29)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(28), dp(26), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(35, 43, 61), Color.rgb(17, 24, 39), Color.rgb(9, 13, 22)))
        }
        subtitle = TextView(this).apply {
            textSize = 15f; gravity = Gravity.CENTER
            setTextColor(0xFFCFD8E6.toInt()); setPadding(0, dp(20), 0, dp(8))
        }
        number = TextView(this).apply {
            textSize = 27f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(18))
        }
        actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        root.addView(TextView(this).apply {
            text = "CHATWORK PHONE"; textSize = 12f; letterSpacing = .15f
            gravity = Gravity.CENTER; setTextColor(0xFFB7C5D9.toInt())
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(subtitle, LinearLayout.LayoutParams(-1, -2))
        root.addView(number, LinearLayout.LayoutParams(-1, -2))
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        render()
        if (isDefaultDialer()) handleDialIntent(intent)
    }
    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, receiver,
            IntentFilter(JarvisInCallService.ACTION_CALL_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        JarvisInCallService.activeCall?.let {
            currentState = it.state
            currentNumber = it.details.handle?.schemeSpecificPart.orEmpty()
            incoming = it.details.callDirection == Call.Details.DIRECTION_INCOMING
        }
        render()
    }
    override fun onStop() { runCatching { unregisterReceiver(receiver) }; super.onStop() }
    private fun isDefaultDialer() =
        (getSystemService(TELECOM_SERVICE) as TelecomManager).defaultDialerPackage == packageName

    private fun render() {
        actions.removeAllViews()
        if (!isDefaultDialer()) {
            subtitle.text = "Choose ChatWork as your default Phone app to manage SIM calls."
            number.text = "Your current dialer stays unchanged until you approve."
            addAction("Set as default Phone app", 0xFF168C65.toInt()) { requestDialerRole() }
            addAction("Not now", 0xFF4B5B70.toInt()) { finish() }
            return
        }
        when (currentState) {
            Call.STATE_RINGING -> {
                subtitle.text = "Incoming SIM call"
                number.text = currentNumber.ifBlank { "Unknown caller" }
                addAction("Answer", 0xFF159B68.toInt()) { JarvisInCallService.instance?.answer() }
                addAction("Decline", 0xFFD94452.toInt()) { JarvisInCallService.instance?.reject() }
            }
            Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_HOLDING -> {
                subtitle.text = when (currentState) {
                    Call.STATE_ACTIVE -> "Connected"
                    Call.STATE_HOLDING -> "On hold"
                    Call.STATE_DIALING -> "Calling…"
                    else -> "Connecting…"
                }
                number.text = currentNumber.ifBlank { "SIM call" }
                addAction(if (muted) "Unmute microphone" else "Mute microphone", 0xFF43566F.toInt()) {
                    muted = !muted; JarvisInCallService.instance?.mute(muted); render()
                }
                addAction(if (speaker) "Speaker off" else "Speaker on", 0xFF43566F.toInt()) {
                    speaker = !speaker; JarvisInCallService.instance?.speaker(speaker); render()
                }
                addAction(if (held) "Resume call" else "Hold call", 0xFF43566F.toInt()) {
                    held = !held
                    if (held) JarvisInCallService.instance?.hold() else JarvisInCallService.instance?.unhold()
                }
                addAction("End call", 0xFFD94452.toInt()) { JarvisInCallService.instance?.disconnect() }
            }
            else -> {
                subtitle.text = "SIM calling"
                number.text = "Enter a phone number"
                val input = EditText(this).apply {
                    hint = "Phone number"; setHintTextColor(0xFF9BAAC0.toInt())
                    setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
                    inputType = android.text.InputType.TYPE_CLASS_PHONE
                    setText(pendingDialNumber)
                    setSelection(text.length)
                }
                actions.addView(input, LinearLayout.LayoutParams(-1, dp(58)))
                addAction("Call", 0xFF159B68.toInt()) {
                    val dial = input.text.toString().trim()
                    if (dial.isBlank()) Toast.makeText(this, "Enter a phone number first.", Toast.LENGTH_SHORT).show()
                    else runCatching {
                        (getSystemService(TELECOM_SERVICE) as TelecomManager)
                            .placeCall(Uri.fromParts("tel", dial, null), Bundle())
                    }.onFailure { Toast.makeText(this, "Could not start call: " + (it.message ?: "permission required"), Toast.LENGTH_LONG).show() }
                }
            }
        }
    }
    private fun handleDialIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "tel") {
            pendingDialNumber = uri.schemeSpecificPart.orEmpty()
            currentNumber = pendingDialNumber
            render()
        }
    }
    private fun requestDialerRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                @Suppress("DEPRECATION")
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQUEST_DIALER_ROLE)
            } else Toast.makeText(this, "Android dialer role is unavailable.", Toast.LENGTH_LONG).show()
        } else Toast.makeText(this, "Open Settings > Apps > Default apps > Phone app.", Toast.LENGTH_LONG).show()
    }
    @Deprecated("Deprecated by Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_DIALER_ROLE) {
            Toast.makeText(this, if (resultCode == RESULT_OK) "ChatWork is now the default Phone app." else "Default Phone app was not changed.", Toast.LENGTH_LONG).show()
            render()
        }
    }
    private fun addAction(label: String, color: Int, action: () -> Unit) {
        actions.addView(Button(this).apply {
            text = label; textSize = 15f; isAllCaps = false; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(color); cornerRadius = dp(30).toFloat() }
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(7); bottomMargin = dp(7) })
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    companion object {
        const val EXTRA_FROM_TELECOM = "from_telecom"
        private const val REQUEST_DIALER_ROLE = 9401
    }
}
