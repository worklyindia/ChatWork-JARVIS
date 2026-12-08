package com.worklyindia.aivoice.openuiphone

import com.worklyindia.aivoice.R

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import java.util.Locale
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateTopPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.worklyindia.aivoice.openuiphone.service.InCallManager
import com.worklyindia.aivoice.openuiphone.ui.screen.DialerScreen
import com.worklyindia.aivoice.openuiphone.ui.theme.MyApplicationTheme
import com.worklyindia.aivoice.openuiphone.viewmodel.DialerViewModel

class OpenUiPhoneActivity : ComponentActivity() {

  private val viewModel: DialerViewModel by viewModels()

  private var hasPromptedInitialRole = false

  private val requestPermissionsLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
  ) { _ ->
    viewModel.loadCallLogs(this)
    viewModel.loadContacts(this)
    viewModel.registerContentObservers(this)
    if (isDefaultDialer()) requestCallLogPermissionIfNeeded() else requestDefaultDialerRole(forcePrompt = false)
    checkOverlayPermission()
  }

  private val requestDefaultDialerLauncher = registerForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) { _ ->
    viewModel.loadCallLogs(this)
    viewModel.loadContacts(this)
    if (isDefaultDialer()) {
      android.widget.Toast.makeText(this, getString(R.string.opui_app_set_default_success), android.widget.Toast.LENGTH_SHORT).show()
      requestCallLogPermissionIfNeeded()
    }
    checkOverlayPermission()
  }

  override fun attachBaseContext(newBase: Context) {
    val configuration = android.content.res.Configuration(newBase.resources.configuration)
    configuration.setLocale(Locale.ENGLISH)
    super.attachBaseContext(newBase.createConfigurationContext(configuration))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    InCallManager.init(this)
    viewModel.initPreferences(this)
    enableEdgeToEdge()
    // Keep Phone call UI edge-to-edge; do not let the Activity reserve a second status-bar inset.
    WindowCompat.setDecorFitsSystemWindows(window, false)
    applyHighestRefreshRate()

    lifecycleScope.launch {
      InCallManager.activeCall.collect { state ->
        if (state != null) {
          enableLockScreenFlags()
        } else {
          disableLockScreenFlags()
        }
      }
    }

    com.worklyindia.aivoice.openuiphone.service.CallNotificationManager.setupNotificationChannels(this)
    com.worklyindia.aivoice.openuiphone.ui.theme.ThemeManager.init(this)
    com.worklyindia.aivoice.openuiphone.util.ContactsStorageStore.init(this)
    handleAnswerIntent(intent)
    handleDialOrCallIntent(intent)

    setContent {
      MyApplicationTheme {
        // Read Compose theme values during composition, then apply them to the Window.
        val phoneBackgroundColor = androidx.compose.material3.MaterialTheme.colorScheme.background
        val useDarkStatusBarIcons = phoneBackgroundColor.luminance() > 0.5f
        // Draw one continuous app-theme surface behind the status bar on Android 15+.
        SideEffect {
          @Suppress("DEPRECATION")
          run { window.statusBarColor = android.graphics.Color.TRANSPARENT }
          WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            useDarkStatusBarIcons
        }

        LaunchedEffect(Unit) {
          // Android restricts call-log access until the app is selected as the default dialer.
          // Ask for the Dialer role first, then request runtime permissions.
          if (!hasBasicPhonePermissions()) {
            requestRequiredPermissions()
          } else if (isDefaultDialer()) {
            requestCallLogPermissionIfNeeded()
          } else {
            requestDefaultDialerRole(forcePrompt = false)
          }
          checkOverlayPermission(forcePrompt = true)
        }

        Surface(
          modifier = Modifier.fillMaxSize(),
          color = phoneBackgroundColor
        ) {
          Box(modifier = Modifier.fillMaxSize()) {
            // Draw the status-bar backing first so the page content remains interactive
            // if this device lays out Compose content beneath the system status bar.
            Box(
              modifier = Modifier
                .align(androidx.compose.ui.Alignment.TopCenter)
                .fillMaxWidth()
                .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .background(phoneBackgroundColor)
            )
            DialerScreen(
              viewModel = viewModel,
              onRequestDefaultDialer = {
                requestDefaultDialerRole(forcePrompt = true, notifyIfAlreadyDefault = true)
                checkOverlayPermission(forcePrompt = true)
              }
            )
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (InCallManager.activeCall.value != null) {
      enableLockScreenFlags()
    }
    handleAnswerIntent(intent)
    handleDialOrCallIntent(intent)
  }

  private fun handleAnswerIntent(intent: Intent?) {
    if (intent?.action == "ACTION_ANSWER_CALL") {
      InCallManager.answerCall()
    }
  }

  private fun handleDialOrCallIntent(intent: Intent?) {
    if (intent == null || intent.getBooleanExtra("handled_dial_intent", false)) return
    intent.putExtra("handled_dial_intent", true)

    val action = intent.action ?: return
    val data: Uri? = intent.data

    var phoneNumber = data?.schemeSpecificPart
    if (phoneNumber.isNullOrEmpty() && intent.hasExtra(Intent.EXTRA_PHONE_NUMBER)) {
      phoneNumber = intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER)
    }

    if (!phoneNumber.isNullOrEmpty()) {
      val decodedNumber = Uri.decode(phoneNumber).trim()
      if (action == Intent.ACTION_CALL) {
        viewModel.initiateCall(decodedNumber, context = this)
      } else if (action == Intent.ACTION_DIAL || action == Intent.ACTION_VIEW) {
        viewModel.selectNumber(decodedNumber)
      }
    }
  }

  private fun enableLockScreenFlags() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
        WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
      )
    }
  }

  private fun disableLockScreenFlags() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(false)
      setTurnScreenOn(false)
    } else {
      @Suppress("DEPRECATION")
      window.clearFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
        WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
      )
    }
  }

  private fun checkOverlayPermission(forcePrompt: Boolean = false) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
      if (forcePrompt) {
        try {
          val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
          )
          startActivity(intent)
        } catch (_: Exception) {}
      }
    }
  }

  override fun onResume() {
    super.onResume()
    com.worklyindia.aivoice.openuiphone.service.AppVisibility.isForeground = true
    com.worklyindia.aivoice.openuiphone.service.IncomingCallOverlay.hide()
    applyHighestRefreshRate()
    if (hasRequiredPermissions()) {
      viewModel.registerContentObservers(this)
      viewModel.loadCallLogs(this)
      viewModel.loadContacts(this)
    }
  }

  override fun onPause() {
    super.onPause()
    com.worklyindia.aivoice.openuiphone.service.AppVisibility.isForeground = false
    // Keep call controls available while the user is in other apps: the island
    // becomes a compact in-call card (speaker / mute / end).
    val state = com.worklyindia.aivoice.openuiphone.service.InCallManager.activeCall.value
    val ongoing = state != null && (
      state.state == android.telecom.Call.STATE_ACTIVE ||
        state.state == android.telecom.Call.STATE_DIALING ||
        state.state == android.telecom.Call.STATE_CONNECTING
      )
    if (ongoing && state != null) {
      com.worklyindia.aivoice.openuiphone.service.IncomingCallOverlay.showActive(this, state)
    }
  }

  private fun requestCallLogPermissionIfNeeded() {
    if (isDefaultDialer() &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED
    ) {
      requestPermissionsLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG))
    }
  }

  private fun hasBasicPhonePermissions(): Boolean {
    val permissions = mutableListOf(
      Manifest.permission.READ_CONTACTS,
      Manifest.permission.CALL_PHONE,
      Manifest.permission.READ_PHONE_STATE
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      permissions.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
  }

  private fun hasRequiredPermissions(): Boolean {
    val permissions = mutableListOf(
      Manifest.permission.READ_CALL_LOG,
      Manifest.permission.READ_CONTACTS,
      Manifest.permission.CALL_PHONE,
      Manifest.permission.READ_PHONE_STATE
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      permissions.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
  }

  private fun requestRequiredPermissions() {
    val permissionsNeeded = mutableListOf<String>()
    if (isDefaultDialer() && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.READ_CALL_LOG)
    }
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.READ_CONTACTS)
    }
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.WRITE_CONTACTS)
    }
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.CALL_PHONE)
    }
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.READ_PHONE_STATE)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
    }

    if (permissionsNeeded.isNotEmpty()) {
      requestPermissionsLauncher.launch(permissionsNeeded.toTypedArray())
    } else {
      requestDefaultDialerRole(forcePrompt = false)
    }
  }

  private fun isDefaultDialer(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roleManager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
      roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
    } else {
      val telecomManager = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
      telecomManager?.defaultDialerPackage == packageName
    }
  }

  fun requestDefaultDialerRole(forcePrompt: Boolean = false, notifyIfAlreadyDefault: Boolean = false) {
    if (isDefaultDialer()) {
      if (notifyIfAlreadyDefault) {
        android.widget.Toast.makeText(this, getString(R.string.opui_app_already_default), android.widget.Toast.LENGTH_SHORT).show()
      }
      return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val roleManager = getSystemService(Context.ROLE_SERVICE) as? RoleManager
      if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
        if (forcePrompt || !hasPromptedInitialRole) {
          hasPromptedInitialRole = true
          val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
          requestDefaultDialerLauncher.launch(intent)
        }
      }
    } else {
      val telecomManager = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
      if (telecomManager != null) {
        if (forcePrompt || !hasPromptedInitialRole) {
          hasPromptedInitialRole = true
          val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
          }
          requestDefaultDialerLauncher.launch(intent)
        }
      }
    }
  }

  /**
   * Requests the highest refresh rate the panel supports (e.g. 120/144/165 Hz)
   * while keeping the current resolution. Some OEM panels report high refresh
   * modes only through Display.Mode, so both preferredDisplayModeId and
   * preferredRefreshRate are applied.
   */
  private fun applyHighestRefreshRate() {
    try {
      val display: android.view.Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        display
      } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay
      }
      if (display == null) return

      val modes = display.supportedModes
      if (modes.isEmpty()) return

      val current = display.mode
      val sameResolution = modes.filter {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
      }
      val candidates = sameResolution.ifEmpty { modes.toList() }
      val fastest = candidates.maxByOrNull { it.refreshRate } ?: return

      val attributes = window.attributes
      if (attributes.preferredDisplayModeId == fastest.modeId &&
        attributes.preferredRefreshRate == fastest.refreshRate
      ) {
        return
      }

      attributes.preferredDisplayModeId = fastest.modeId
      attributes.preferredRefreshRate = fastest.refreshRate
      window.attributes = attributes
    } catch (_: Exception) {}
  }
}
