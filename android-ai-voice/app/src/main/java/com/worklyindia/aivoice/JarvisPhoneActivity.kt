package com.worklyindia.aivoice

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import java.util.Locale
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AlphaAnimation
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * ChatWork's Samsung One UI-inspired SIM dialer.
 * Uses Android Telecom for carrier calls and the system CallLog/Contacts providers.
 * This is an original implementation; it does not contain Samsung proprietary assets.
 */
class JarvisPhoneActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var headerTitle: TextView
    private lateinit var headerSubtitle: TextView
    private lateinit var content: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var numberInput: EditText
    private var currentNumber = ""
    private var pendingDialNumber = ""
    private var currentState = Call.STATE_DISCONNECTED
    private var incoming = false
    private var muted = false
    private var speaker = false
    private var held = false
    private var selectedTab = TAB_KEYPAD
    private var pendingCallAfterPermission = false
    private var callCount = 0
    private var audioRoute = CallAudioState.ROUTE_EARPIECE
    private var supportedRoutes = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER
    private var showDtmf = false
    private var selectedContact: Pair<String, String>? = null
    private var lastCallConnectTime = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var timerView: TextView? = null
    private val timerTick = object : Runnable {
        override fun run() {
            timerView?.text = callDurationText()
            handler.postDelayed(this, 1000L)
        }
    }
    private val dark: Boolean get() = (resources.configuration.uiMode and 0x30) == 0x20
    private val bg: Int get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface: Int get() = if (dark) Color.rgb(31, 32, 35) else Color.WHITE
    private val primary: Int get() = if (dark) Color.WHITE else Color.rgb(24, 27, 32)
    private val secondary: Int get() = if (dark) 0xFFB9BDC5.toInt() else 0xFF6B7078.toInt()
    private val accent: Int get() = if (dark) 0xFFB5D5FF.toInt() else 0xFF1769C2.toInt()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != JarvisInCallService.ACTION_CALL_CHANGED) return
            currentState = intent.getIntExtra(JarvisInCallService.EXTRA_STATE, Call.STATE_DISCONNECTED)
            currentNumber = intent.getStringExtra(JarvisInCallService.EXTRA_NUMBER).orEmpty()
            incoming = intent.getBooleanExtra(JarvisInCallService.EXTRA_INCOMING, false)
            callCount = intent.getIntExtra(JarvisInCallService.EXTRA_CALL_COUNT, 0)
            audioRoute = intent.getIntExtra(JarvisInCallService.EXTRA_AUDIO_ROUTE, audioRoute)
            supportedRoutes = intent.getIntExtra(JarvisInCallService.EXTRA_SUPPORTED_ROUTES, supportedRoutes)
            lastCallConnectTime = JarvisInCallService.activeCall?.details?.connectTimeMillis ?: 0L
            render()
        }
    }

  override fun attachBaseContext(newBase: Context) {
    val configuration = android.content.res.Configuration(newBase.resources.configuration)
    configuration.setLocale(Locale.ENGLISH)
    super.attachBaseContext(newBase.createConfigurationContext(configuration))
  }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        applySystemBars()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        // Keep the page root flush with the screen. Apply the status-bar inset
        // to the shared header itself (not the whole root), so the header starts
        // immediately below the status bar on every Phone tab without shifting
        // the page body or creating an extra top gap.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(cutout.left, 0, cutout.right, 0)
            windowInsets
        }
        headerTitle = TextView(this).apply {
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primary)
        }
        headerSubtitle = TextView(this).apply {
            textSize = 12f
            setTextColor(secondary)
        }
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(surface)
            elevation = dp(8).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), dp(4))
            addView(headerTitle)
            addView(headerSubtitle)
        }
        // Header typography must not add hidden font-leading above the title.
        headerTitle.includeFontPadding = false
        headerSubtitle.includeFontPadding = false
        ViewCompat.setOnApplyWindowInsetsListener(header) { view, windowInsets ->
            val topInset = windowInsets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            view.setPadding(dp(18), topInset, dp(18), dp(4))
            windowInsets
        }
        ViewCompat.setOnApplyWindowInsetsListener(bottomBar) { view, windowInsets ->
            val bottomInset = windowInsets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
            ).bottom
            view.setPadding(0, dp(5), 0, dp(3) + bottomInset)
            view.layoutParams?.let { params ->
                params.height = dp(68) + bottomInset
                view.layoutParams = params
            }
            windowInsets
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(0, 0, 1f))
        root.addView(bottomBar, LinearLayout.LayoutParams(-1, dp(68)))
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        render()
        if (isDefaultDialer()) handleDialIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDialIntent(intent)
        render()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, receiver,
            IntentFilter(JarvisInCallService.ACTION_CALL_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        JarvisInCallService.activeCall?.let {
            currentState = it.state
            currentNumber = it.details.handle?.schemeSpecificPart.orEmpty()
            incoming = Build.VERSION.SDK_INT >= 29 && it.details.callDirection == Call.Details.DIRECTION_INCOMING
            callCount = synchronized(JarvisInCallService.calls) { JarvisInCallService.calls.count { call -> call.state != Call.STATE_DISCONNECTED } }
            lastCallConnectTime = it.details.connectTimeMillis
        }
        render()
        handler.post(timerTick)
    }

    override fun onStop() {
        handler.removeCallbacks(timerTick)
        runCatching { unregisterReceiver(receiver) }
        super.onStop()
    }

    private fun applySystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 23) {
            window.decorView.systemUiVisibility =
                if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    private fun isDefaultDialer() =
        (getSystemService(TELECOM_SERVICE) as TelecomManager).defaultDialerPackage == packageName

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun render() {
        content.removeAllViews()
        bottomBar.removeAllViews()
        timerView = null
        if (!isDefaultDialer()) {
            headerTitle.text = "Phone"
            headerSubtitle.text = "Make ChatWork your default Phone app"
            addPanel(content, "Use ChatWork for SIM calls",
                "Android requires your approval before ChatWork can manage incoming and outgoing cellular calls.")
            addPrimaryButton(content, "Set as default Phone app") { requestDialerRole() }
            addTextButton(content, "Not now") { finish() }
            return
        }
        when (currentState) {
            Call.STATE_RINGING -> renderIncoming()
            Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_HOLDING -> renderOngoing()
            else -> {
                if (selectedContact != null) renderContactDetails()
                else when (selectedTab) {
                    TAB_RECENTS -> renderRecents()
                    TAB_CONTACTS -> renderContacts()
                    else -> renderKeypad()
                }
                renderBottomBar()
            }
        }
        content.startAnimation(AlphaAnimation(0.0f, 1.0f).apply { duration = 180L })
    }

    private fun renderKeypad() {
        headerTitle.text = "Keypad"
        headerSubtitle.text = "Enter a number to make a SIM call"
        numberInput = EditText(this).apply {
            hint = "Enter number"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(primary)
            setHintTextColor(secondary)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = rounded(surface, 18)
            setText(pendingDialNumber)
            setSelection(text.length)
            showSoftInputOnFocus = false
        }
        content.addView(numberInput, LinearLayout.LayoutParams(-1, dp(68)).apply {
            setMargins(dp(18), dp(12), dp(18), dp(12))
        })
        val keys = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        keys.forEach { row ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            row.forEach { (digit, letters) ->
                val key = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = rounded(surface, 50)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        numberInput.append(digit)
                        pendingDialNumber = numberInput.text.toString()
                    }
                    addView(TextView(this@JarvisPhoneActivity).apply {
                        text = digit; textSize = 27f; gravity = Gravity.CENTER
                        setTextColor(primary)
                    })
                    if (letters.isNotEmpty()) addView(TextView(this@JarvisPhoneActivity).apply {
                        text = letters; textSize = 9f; letterSpacing = .12f
                        gravity = Gravity.CENTER; setTextColor(secondary)
                    })
                }
                line.addView(key, LinearLayout.LayoutParams(0, dp(66), 1f).apply {
                    setMargins(dp(8), dp(5), dp(8), dp(5))
                })
            }
            content.addView(line, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(12), 0, dp(12), 0)
            })
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val erase = roundButton("⌫", surface, primary) {
            val value = numberInput.text.toString()
            if (value.isNotEmpty()) numberInput.setText(value.dropLast(1))
            numberInput.setSelection(numberInput.text.length)
            pendingDialNumber = numberInput.text.toString()
        }
        controls.addView(erase, LinearLayout.LayoutParams(dp(58), dp(58)).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
        val call = ImageView(this).apply {
            setImageResource(R.drawable.ic_phone_call)
            setColorFilter(Color.WHITE)
            background = rounded(0xFF159B68.toInt(), 50)
            setPadding(dp(19), dp(15), dp(19), dp(15))
            contentDescription = "Place SIM call"
            setOnClickListener {
                pendingDialNumber = numberInput.text.toString().trim()
                startSimCall(pendingDialNumber)
            }
        }
        controls.addView(call, LinearLayout.LayoutParams(dp(68), dp(58)).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
        val addContact = roundButton("+", surface, primary) {
            Toast.makeText(this, "Save contacts in your phone Contacts app.", Toast.LENGTH_SHORT).show()
        }
        controls.addView(addContact, LinearLayout.LayoutParams(dp(58), dp(58)).apply { setMargins(dp(12), dp(8), dp(12), dp(8)) })
        content.addView(controls)
    }

    private fun renderRecents() {
        headerTitle.text = "Recents"
        headerSubtitle.text = "Your recent SIM calls"
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) {
            addPanel(content, "Allow call history access", "ChatWork needs Call log permission to show recent incoming, outgoing and missed calls.")
            addPrimaryButton(content, "Allow call history") { requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), REQ_CALL_LOG) }
            return
        }
        val rows = queryCallLog()
        if (rows.isEmpty()) addPanel(content, "No recent calls", "Your call history will appear here.")
        rows.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(13), dp(18), dp(13))
                background = rounded(surface, 18)
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(this).apply {
                text = item.first; textSize = 17f; setTextColor(primary)
            })
            info.addView(TextView(this).apply {
                text = item.second; textSize = 12f; setTextColor(secondary)
            })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            val call = TextView(this).apply {
                text = "☎"; textSize = 23f; gravity = Gravity.CENTER
                setTextColor(accent); setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { startSimCall(item.third) }
            }
            row.addView(call)
            row.setOnClickListener {
                pendingDialNumber = item.third
                selectedContact = item.first to item.third
                render()
            }
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(16), dp(5), dp(16), dp(5))
            })
        }
    }

    private fun renderContacts() {
        headerTitle.text = "Contacts"
        headerSubtitle.text = "People saved on your phone"
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            addPanel(content, "Allow contacts access", "ChatWork needs Contacts permission to show names and phone numbers.")
            addPrimaryButton(content, "Allow contacts") { requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS) }
            return
        }
        val search = EditText(this).apply {
            hint = "Search contacts"; textSize = 16f
            setTextColor(primary); setHintTextColor(secondary)
            background = rounded(surface, 16)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    renderContactRows(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(54)).apply {
            setMargins(dp(16), dp(8), dp(16), dp(12))
        })
        renderContactRows("")
    }

    private fun renderContactRows(filter: String) {
        content.removeViews(1, (content.childCount - 1).coerceAtLeast(0))
        val contacts = queryContacts().filter {
            it.first.contains(filter, true) || it.second.contains(filter, true)
        }
        if (contacts.isEmpty()) addPanel(content, "No contacts found", "Try another name or number.")
        contacts.forEach { (name, phone) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(12), dp(18), dp(12))
                background = rounded(surface, 18)
            }
            val avatar = TextView(this).apply {
                text = name.firstOrNull()?.uppercase() ?: "?"
                textSize = 18f; gravity = Gravity.CENTER
                setTextColor(if (dark) Color.BLACK else Color.WHITE)
                background = rounded(accent, 40)
            }
            row.addView(avatar, LinearLayout.LayoutParams(dp(42), dp(42)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(TextView(this).apply { text = name; textSize = 16f; setTextColor(primary) })
            info.addView(TextView(this).apply { text = phone; textSize = 12f; setTextColor(secondary) })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(13) })
            row.setOnClickListener { selectedContact = name to phone; render() }
            row.addView(TextView(this).apply {
                text = "☎"; textSize = 22f; setTextColor(accent); setPadding(dp(10), 0, dp(4), 0)
                setOnClickListener { startSimCall(phone) }
            })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(16), dp(4), dp(16), dp(4))
            })
        }
    }

    private fun renderIncoming() {
        headerTitle.text = if (callCount > 1) "Call waiting" else "Incoming call"
        headerSubtitle.text = "SIM · Mobile network"
        addPanel(content, resolveContactName(currentNumber),
            currentNumber.ifBlank { "Private number" } + if (callCount > 1) "\nAnother call is active" else "\nIncoming cellular call")
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        actions.addView(roundButton("×", 0xFFD94352.toInt(), Color.WHITE) {
            JarvisInCallService.instance?.reject()
        }, LinearLayout.LayoutParams(dp(76), dp(76)).apply { setMargins(dp(24), dp(18), dp(24), dp(18)) })
        actions.addView(roundButton("☎", 0xFF16885B.toInt(), Color.WHITE) {
            JarvisInCallService.instance?.answer()
        }, LinearLayout.LayoutParams(dp(76), dp(76)).apply { setMargins(dp(24), dp(18), dp(24), dp(18)) })
        content.addView(actions)
        if (callCount > 1) addSecondaryButton(content, "Switch calls") { JarvisInCallService.instance?.switchCall() }
    }

    private fun renderOngoing() {
        headerTitle.text = when (currentState) {
            Call.STATE_HOLDING -> "Call on hold"
            Call.STATE_DIALING -> "Calling…"
            Call.STATE_CONNECTING -> "Connecting…"
            else -> "Ongoing call"
        }
        headerSubtitle.text = "SIM · Mobile network"
        addPanel(content, resolveContactName(currentNumber), currentNumber)
        timerView = TextView(this).apply {
            text = callDurationText()
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(secondary)
            setPadding(0, dp(6), 0, dp(14))
        }
        content.addView(timerView, LinearLayout.LayoutParams(-1, -2))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row1.addView(callControl(if (muted) "Unmute" else "Mute", "◖", muted) {
            muted = !muted
            JarvisInCallService.instance?.mute(muted)
            render()
        })
        row1.addView(callControl(if (audioRoute == CallAudioState.ROUTE_SPEAKER) "Speaker on" else "Speaker",
            "◉", audioRoute == CallAudioState.ROUTE_SPEAKER) {
            val route = if (audioRoute == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_EARPIECE else CallAudioState.ROUTE_SPEAKER
            JarvisInCallService.instance?.setRoute(route)
        })
        if (supportedRoutes and CallAudioState.ROUTE_BLUETOOTH != 0) {
            row1.addView(callControl("Bluetooth", "ᛒ", audioRoute == CallAudioState.ROUTE_BLUETOOTH) {
                val route = if (audioRoute == CallAudioState.ROUTE_BLUETOOTH) CallAudioState.ROUTE_EARPIECE else CallAudioState.ROUTE_BLUETOOTH
                JarvisInCallService.instance?.setRoute(route)
            })
        }
        content.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row2.addView(callControl("Keypad", "▦", showDtmf) { showDtmf = !showDtmf; render() })
        row2.addView(callControl(if (currentState == Call.STATE_HOLDING) "Resume" else "Hold", "Ⅱ", currentState == Call.STATE_HOLDING) {
            if (currentState == Call.STATE_HOLDING) JarvisInCallService.instance?.unhold()
            else JarvisInCallService.instance?.hold()
        })
        if (callCount > 1) row2.addView(callControl("Swap", "⇄", false) { JarvisInCallService.instance?.switchCall() })
        content.addView(row2)
        if (showDtmf) renderDtmfPad()
        addDangerButton(content, "End call") { JarvisInCallService.instance?.disconnect() }
    }

    private fun callControl(label: String, glyph: String, selected: Boolean, action: () -> Unit): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { action() }
        }
        column.addView(TextView(this).apply {
            text = glyph; textSize = 24f; gravity = Gravity.CENTER
            setTextColor(if (selected) Color.WHITE else primary)
            background = rounded(if (selected) accent else surface, 50)
            setPadding(dp(15), dp(12), dp(15), dp(12))
        })
        column.addView(TextView(this).apply {
            text = label; textSize = 11f; gravity = Gravity.CENTER; setTextColor(secondary)
            setPadding(0, dp(5), 0, 0)
        })
        return column
    }

    private fun renderDtmfPad() {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), dp(8)) }
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#").chunked(3).forEach { digits ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            digits.forEach { digit ->
                row.addView(roundButton(digit, surface, primary) {
                    val service = JarvisInCallService.instance
                    service?.playDtmf(digit.first())
                    handler.postDelayed({ service?.stopDtmf() }, 180L)
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(6), dp(4), dp(6), dp(4)) })
            }
            grid.addView(row)
        }
        content.addView(grid)
    }

    private fun callDurationText(): String {
        val started = JarvisInCallService.activeCall?.details?.connectTimeMillis ?: lastCallConnectTime
        if (started <= 0L) return if (currentState == Call.STATE_HOLDING) "On hold" else "Connecting…"
        val seconds = ((System.currentTimeMillis() - started).coerceAtLeast(0L) / 1000L)
        return String.format("%02d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun resolveContactName(number: String): String {
        if (number.isBlank()) return "Unknown caller"
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return number
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() } ?: number
                } else number
            } ?: number
        }.getOrDefault(number)
    }

    private fun renderContactDetails() {
        val selected = selectedContact ?: return
        headerTitle.text = selected.first
        headerSubtitle.text = "Contact details"
        addPanel(content, selected.first, selected.second)
        addPrimaryButton(content, "Call") { startSimCall(selected.second) }
        addSecondaryButton(content, "Message") {
            runCatching { startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", selected.second, null))) }
                .onFailure { Toast.makeText(this, "No messaging app is available.", Toast.LENGTH_SHORT).show() }
        }
        addSecondaryButton(content, "Copy number") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Phone number", selected.second))
            Toast.makeText(this, "Number copied.", Toast.LENGTH_SHORT).show()
        }
        addTextButton(content, "Back to contacts") { selectedContact = null; render() }
    }

    private fun renderBottomBar() {
        val tabs = listOf(
            Triple(TAB_RECENTS, R.drawable.ic_phone_tab_recents, "Recents"),
            Triple(TAB_CONTACTS, R.drawable.ic_phone_tab_contacts, "Contacts"),
            Triple(TAB_KEYPAD, R.drawable.ic_phone_tab_keypad, "Keypad")
        )
        tabs.forEach { (tab, icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, dp(3))
                setOnClickListener {
                    selectedTab = tab
                    selectedContact = null
                    render()
                }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(if (selectedTab == tab) accent else secondary)
                contentDescription = label
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            item.addView(TextView(this).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(if (selectedTab == tab) accent else secondary)
                setPadding(0, dp(3), 0, 0)
            })
            bottomBar.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun startSimCall(value: String) {
        val dial = value.trim()
        if (dial.isBlank()) {
            Toast.makeText(this, "Enter a phone number first.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            pendingDialNumber = dial
            pendingCallAfterPermission = true
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_CALL_PHONE)
            return
        }
        runCatching {
            (getSystemService(TELECOM_SERVICE) as TelecomManager)
                .placeCall(Uri.fromParts("tel", dial, null), Bundle())
        }.onFailure {
            Toast.makeText(this, "Could not start call: " + (it.message ?: "check Phone permission"), Toast.LENGTH_LONG).show()
        }
    }

    private fun queryCallLog(): List<Triple<String, String, String>> {
        val rows = mutableListOf<Triple<String, String, String>>()
        val projection = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE)
        runCatching {
            contentResolver.query(CallLog.Calls.CONTENT_URI, projection, null, null,
                CallLog.Calls.DATE + " DESC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val number = cursor.getString(0).orEmpty()
                    val name = resolveContactName(number)
                    val type = cursor.getInt(1)
                    val date = android.text.format.DateFormat.getMediumDateFormat(this).format(cursor.getLong(2))
                    val label = when (type) {
                        CallLog.Calls.MISSED_TYPE -> "Missed · $date"
                        CallLog.Calls.INCOMING_TYPE -> "Incoming · $date"
                        CallLog.Calls.OUTGOING_TYPE -> "Outgoing · $date"
                        else -> "Call · $date"
                    }
                    rows.add(Triple(name, label, number))
                }
            }
        }
        return rows
    }

    private fun queryContacts(): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        runCatching {
            contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection,
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use { cursor ->
                while (cursor.moveToNext() && rows.size < 250) {
                    rows.add(cursor.getString(0).orEmpty() to cursor.getString(1).orEmpty())
                }
            }
        }
        return rows.distinctBy { it.second }
    }

    private fun handleDialIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "tel") {
            pendingDialNumber = uri.schemeSpecificPart.orEmpty()
            selectedTab = TAB_KEYPAD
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
            Toast.makeText(this,
                if (resultCode == RESULT_OK) "ChatWork is now the default Phone app." else "Default Phone app was not changed.",
                Toast.LENGTH_LONG).show()
            render()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_CALL_PHONE -> {
                if (granted && pendingCallAfterPermission) startSimCall(pendingDialNumber)
                else Toast.makeText(this, "Phone permission is needed to place SIM calls.", Toast.LENGTH_SHORT).show()
                pendingCallAfterPermission = false
            }
            REQ_CALL_LOG, REQ_CONTACTS -> {
                if (!granted) Toast.makeText(this, "Permission was not granted.", Toast.LENGTH_SHORT).show()
                render()
            }
        }
    }

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun addPanel(parent: LinearLayout, title: String, description: String) {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
            background = rounded(surface, 24)
            addView(TextView(this@JarvisPhoneActivity).apply {
                text = title; textSize = 23f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(primary)
            })
            addView(TextView(this@JarvisPhoneActivity).apply {
                text = description; textSize = 14f; setTextColor(secondary)
                setPadding(0, dp(8), 0, 0)
            })
        }
        parent.addView(panel, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(14), dp(16), dp(14))
        })
    }

    private fun addPrimaryButton(parent: LinearLayout, label: String, action: () -> Unit) =
        addButton(parent, label, 0xFF1769C2.toInt(), Color.WHITE, action)
    private fun addSecondaryButton(parent: LinearLayout, label: String, action: () -> Unit) =
        addButton(parent, label, if (dark) 0xFF34383F.toInt() else 0xFFE8EDF4.toInt(), primary, action)
    private fun addDangerButton(parent: LinearLayout, label: String, action: () -> Unit) =
        addButton(parent, label, 0xFFD94352.toInt(), Color.WHITE, action)
    private fun addTextButton(parent: LinearLayout, label: String, action: () -> Unit) {
        val button = TextView(this).apply {
            text = label; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(accent); setPadding(dp(16), dp(16), dp(16), dp(16))
            setOnClickListener { action() }
        }
        parent.addView(button, LinearLayout.LayoutParams(-1, dp(54)))
    }
    private fun addButton(parent: LinearLayout, label: String, color: Int, textColor: Int, action: () -> Unit) {
        val button = Button(this).apply {
            text = label; textSize = 15f; isAllCaps = false; setTextColor(textColor)
            background = rounded(color, 28)
            setOnClickListener { action() }
        }
        parent.addView(button, LinearLayout.LayoutParams(-1, dp(56)).apply {
            setMargins(dp(20), dp(6), dp(20), dp(6))
        })
    }
    private fun roundButton(label: String, color: Int, textColor: Int, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label; textSize = 24f; gravity = Gravity.CENTER; setTextColor(textColor)
            background = rounded(color, 40)
            setOnClickListener { action() }
        }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_FROM_TELECOM = "from_telecom"
        private const val REQUEST_DIALER_ROLE = 9401
        private const val REQ_CALL_PHONE = 9402
        private const val REQ_CALL_LOG = 9403
        private const val REQ_CONTACTS = 9404
        private const val TAB_RECENTS = 0
        private const val TAB_CONTACTS = 1
        private const val TAB_KEYPAD = 2
    }
}
