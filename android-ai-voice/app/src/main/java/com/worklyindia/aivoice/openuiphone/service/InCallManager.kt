package com.worklyindia.aivoice.openuiphone.service

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.OutcomeReceiver
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActiveCallState(
  val number: String = "",
  val name: String = "",
  val phoneType: String = "Мобильный телефон",
  val photoUri: String? = null,
  val state: Int = Call.STATE_DIALING,
  val durationSeconds: Long = 0L,
  val isMuted: Boolean = false,
  val isSpeakerOn: Boolean = false,
  val audioRoute: Int = CallAudioState.ROUTE_EARPIECE,
  val audioRouteName: String = "Разговорный динамик",
  val isBluetoothConnected: Boolean = false,
  val bluetoothDeviceName: String? = null,
  val dtmfDigits: String = "",
  val dtmfStatus: String = "",
  val callCount: Int = 1,
  val mergeAvailable: Boolean = false
)

object InCallManager {
  data class ConnectedCallInfo(
    val number: String,
    val name: String,
    val stateLabel: String,
    val phoneAccountLabel: String
  )

  private val _activeCall = MutableStateFlow<ActiveCallState?>(null)
  val activeCall: StateFlow<ActiveCallState?> = _activeCall.asStateFlow()
  private val _callScreenRequests = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
  val callScreenRequests: SharedFlow<Unit> = _callScreenRequests

  fun requestCallScreen() { _callScreenRequests.tryEmit(Unit) }

  /** Snapshot every live SIM call for the in-call More > View contact sheet. */
  fun connectedCallDetails(context: Context): List<ConnectedCallInfo> {
    val liveCalls = runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList())
      .filter { call ->
        call.state == Call.STATE_ACTIVE || call.state == Call.STATE_HOLDING ||
          call.state == Call.STATE_RINGING || call.state == Call.STATE_DIALING ||
          call.state == Call.STATE_CONNECTING
      }
    return liveCalls.map { call ->
      val number = call.details?.handle?.schemeSpecificPart.orEmpty()
      val (savedName, _) = resolveContact(context, number)
      val state = when (call.state) {
        Call.STATE_ACTIVE -> "Connected"
        Call.STATE_HOLDING -> "On hold"
        Call.STATE_RINGING -> "Ringing"
        Call.STATE_DIALING, Call.STATE_CONNECTING -> "Connecting"
        else -> "Call"
      }
      ConnectedCallInfo(
        number = number,
        name = savedName?.takeIf { it.isNotBlank() } ?: number.ifBlank { "Unknown number" },
        stateLabel = state,
        phoneAccountLabel = call.details?.accountHandle?.id.orEmpty()
      )
    }.sortedBy { if (it.stateLabel == "Connected") 0 else if (it.stateLabel == "On hold") 1 else 2 }
  }

  private var currentCall: Call? = null
  private var callService: InCallService? = null
  private var availableCallEndpoints: List<CallEndpoint> = emptyList()
  private var currentCallEndpoint: CallEndpoint? = null
  private var timerJob: Job? = null
  private var dtmfToneJob: Job? = null
  private var dtmfTargetCall: Call? = null
  private const val DTMF_TONE_DURATION_MS = 500L
  private const val DTMF_INTER_DIGIT_GAP_MS = 500L
  // DTMF commands must be serialized: Telecom forwards play/stop in call order.
  private val pendingDtmfDigits = mutableListOf<Char>()
  private var pendingName: String? = null
  private var pendingPhotoUri: String? = null
  private var wasRingingBeforeDisconnect = false
  private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

  private var cpuWakeLock: PowerManager.WakeLock? = null
  private var proximityWakeLock: PowerManager.WakeLock? = null
  private var appContext: Context? = null

  private val callCallback = object : Call.Callback() {
    override fun onStateChanged(call: Call, state: Int) {
      super.onStateChanged(call, state)
      handleCallStateChange(call, state)
      refreshCallTopology()
    }

    override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) {
      super.onConferenceableCallsChanged(call, conferenceableCalls)
      refreshCallTopology()
    }

    override fun onDetailsChanged(call: Call, details: Call.Details) {
      super.onDetailsChanged(call, details)
      refreshCallTopology()
    }
  }

  fun init(context: Context) {
    appContext = context.applicationContext
  }

  fun registerCallService(service: InCallService) {
    callService = service
    service.callAudioState?.let { updateAudioState(it) }
    if (Build.VERSION.SDK_INT >= 34) {
      runCatching { service.currentCallEndpoint }.getOrNull()?.let { updateCallEndpoint(it) }
    }
  }

  fun updateAvailableCallEndpoints(endpoints: List<CallEndpoint>) {
    availableCallEndpoints = endpoints.toList()
    if (Build.VERSION.SDK_INT >= 34) {
      callService?.let { service ->
        runCatching { service.currentCallEndpoint }.getOrNull()?.let { updateCallEndpoint(it) }
      }
    }
  }

  fun updateCallEndpoint(endpoint: CallEndpoint) {
    currentCallEndpoint = endpoint
    val route = when (endpoint.endpointType) {
      CallEndpoint.TYPE_SPEAKER -> CallAudioState.ROUTE_SPEAKER
      CallEndpoint.TYPE_BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
      CallEndpoint.TYPE_WIRED_HEADSET -> CallAudioState.ROUTE_WIRED_HEADSET
      else -> CallAudioState.ROUTE_EARPIECE
    }
    val isSpeaker = endpoint.endpointType == CallEndpoint.TYPE_SPEAKER
    val isBluetooth = endpoint.endpointType == CallEndpoint.TYPE_BLUETOOTH
    _activeCall.update { current ->
      current?.copy(
        isSpeakerOn = isSpeaker,
        isBluetoothConnected = isBluetooth,
        audioRoute = route,
        audioRouteName = endpoint.endpointName.toString(),
        bluetoothDeviceName = if (isBluetooth) endpoint.endpointName.toString() else null
      )
    }
    updateProximitySensor(isSpeakerOn = isSpeaker, isBluetoothOn = isBluetooth)
    refreshCallNotification()
  }

  fun updateMuteState(isMuted: Boolean) {
    _activeCall.update { it?.copy(isMuted = isMuted) }
    refreshCallNotification()
  }

  private fun refreshCallNotification() {
    val state = _activeCall.value ?: return
    (callService ?: appContext)?.let { context ->
      CallNotificationManager.showActiveCallNotification(
        context = context,
        number = state.number,
        name = state.name,
        durationSec = state.durationSeconds
      )
    }
  }

  private fun requestCallEndpoint(type: Int): Boolean {
    val service = callService ?: return false
    if (Build.VERSION.SDK_INT < 34) return false
    val endpoint = availableCallEndpoints.firstOrNull { it.endpointType == type } ?: return false
    return try {
      service.requestCallEndpointChange(
        endpoint,
        service.mainExecutor,
        object : OutcomeReceiver<Void?, CallEndpointException> {
          override fun onResult(result: Void?) {
            updateCallEndpoint(endpoint)
          }

          override fun onError(error: CallEndpointException) {
            Log.e("InCallManager", "Call audio endpoint request failed", error)
            appContext?.let { context ->
              android.widget.Toast.makeText(context, "Android could not change the call audio route.", android.widget.Toast.LENGTH_SHORT).show()
            }
          }
        }
      )
      true
    } catch (error: Exception) {
      Log.e("InCallManager", "Unable to request call audio endpoint", error)
      false
    }
  }

  fun unregisterCallService() {
    callService = null
  }

  fun onCallAdded(service: InCallService, call: Call) {
    registerCallService(service)
    currentCall = call
    call.registerCallback(callCallback)

    val handle = call.details?.handle?.schemeSpecificPart ?: ""
    val (resolvedName, resolvedPhoto) = resolveContact(service, handle)

    // Only a live phone-book match may supply a caller name/photo.
    // Never reuse a previous call's pending display name for an incoming number.
    val finalName = resolvedName?.takeIf { it.isNotBlank() } ?: handle
    val finalPhoto = resolvedPhoto

    _activeCall.value = ActiveCallState(
      number = if (handle.isNotBlank()) handle else (_activeCall.value?.number ?: ""),
      name = finalName,
      photoUri = finalPhoto,
      state = call.state
    )

    handleCallStateChange(call, call.state)
    refreshCallTopology()
  }

  fun onCallAdded(call: Call) {
    callService?.let { onCallAdded(it, call) } ?: run {
      currentCall = call
      call.registerCallback(callCallback)
      val handle = call.details?.handle?.schemeSpecificPart ?: ""
      val (resolvedName, resolvedPhoto) = appContext?.let { resolveContact(it, handle) } ?: Pair(null, null)
      _activeCall.value = ActiveCallState(
        number = handle,
        name = resolvedName?.takeIf { it.isNotBlank() } ?: handle,
        photoUri = resolvedPhoto,
        state = call.state
      )
      handleCallStateChange(call, call.state)
      refreshCallTopology()
    }
  }

  fun onCallRemoved(call: Call) {
    // Every Telecom Call gets this shared callback; always unregister the removed
    // instance, even when a second call replaced currentCall.
    call.unregisterCallback(callCallback)
    if (dtmfTargetCall === call) {
      try { call.stopDtmfTone() } catch (_: Exception) {}
      pendingDtmfDigits.clear()
      dtmfToneJob?.cancel()
      dtmfToneJob = null
      dtmfTargetCall = null
    }
    refreshCallTopology()
    if (currentCall !== call) return

    val remaining = try { callService?.calls.orEmpty() } catch (_: Exception) { emptyList() }
    val replacement = remaining.firstOrNull { it.state == Call.STATE_ACTIVE }
      ?: remaining.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
      ?: remaining.firstOrNull { it.state == Call.STATE_HOLDING }

    if (replacement != null) {
      currentCall = replacement
      val number = replacement.details?.handle?.schemeSpecificPart.orEmpty()
      val (name, photo) = resolveContact(callService ?: appContext ?: return, number)
      val previous = _activeCall.value
      _activeCall.value = ActiveCallState(
        number = number,
        name = name?.takeIf { it.isNotBlank() } ?: number,
        photoUri = photo,
        state = replacement.state,
        durationSeconds = if (replacement.state == Call.STATE_ACTIVE) previous?.durationSeconds ?: 0L else 0L,
        isMuted = previous?.isMuted ?: false,
        isSpeakerOn = previous?.isSpeakerOn ?: false
      )
      if (replacement.state == Call.STATE_HOLDING && remaining.none { it.state == Call.STATE_ACTIVE }) {
        runCatching { replacement.unhold() }
          .onFailure { Log.e("InCallManager", "Unable to resume the held call after the second call ended", it) }
      }
      handleCallStateChange(replacement, replacement.state)
      return
    }

    currentCall = null
    IncomingCallOverlay.hide()
    refreshCallTopology()
    if (remaining.isEmpty()) {
      scope.launch {
        delay(1200)
        if (callService?.calls.isNullOrEmpty()) endCallState()
      }
    }
  }

  private fun resolveContact(context: Context, number: String): Pair<String?, String?> {
    if (number.isBlank()) return Pair(null, null)
    if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      return Pair(null, null)
    }

    // Primary lookup goes through the phone book table, so it works even for
    // contacts that are not aggregated yet (e.g. just created by this app).
    try {
      val contact = com.worklyindia.aivoice.openuiphone.repository.ContactsRepository
        .findContactForNumber(context, number)
      if (contact != null && contact.name.isNotBlank() && contact.name != number) {
        return Pair(contact.name, contact.photoUri)
      }
    } catch (_: Exception) {}

    return try {
      val uri = ContactsContract.PhoneLookup.CONTENT_FILTER_URI.buildUpon().appendPath(number.trim()).build()
      val projection = arrayOf(
        ContactsContract.PhoneLookup.DISPLAY_NAME,
        ContactsContract.PhoneLookup.PHOTO_URI
      )
      context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
          val photoIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_URI)
          val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
          val photoUri = if (photoIdx >= 0) cursor.getString(photoIdx) else null
          Pair(name, photoUri)
        } else Pair(null, null)
      } ?: Pair(null, null)
    } catch (_: Exception) {
      Pair(null, null)
    }
  }

  private fun acquireCpuWakeLock(context: Context?) {
    val ctx = context ?: callService ?: appContext ?: return
    if (cpuWakeLock == null || cpuWakeLock?.isHeld == false) {
      try {
        val powerManager = ctx.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        cpuWakeLock = powerManager?.newWakeLock(
          PowerManager.PARTIAL_WAKE_LOCK,
          "OpenUI:CpuWakeLock"
        )?.apply {
          setReferenceCounted(false)
          acquire(2 * 60 * 60 * 1000L)
        }
      } catch (_: Exception) {}
    }
  }

  private fun releaseCpuWakeLock() {
    try {
      if (cpuWakeLock?.isHeld == true) {
        cpuWakeLock?.release()
      }
    } catch (_: Exception) {}
    cpuWakeLock = null
  }

  fun updateProximitySensor(isSpeakerOn: Boolean, isBluetoothOn: Boolean) {
    val ctx = callService ?: appContext ?: return
    val state = _activeCall.value?.state
    val isCallOngoing = state == Call.STATE_ACTIVE || state == Call.STATE_DIALING || state == Call.STATE_CONNECTING
    val shouldTurnOffScreen = isCallOngoing && !isSpeakerOn && !isBluetoothOn

    if (shouldTurnOffScreen) {
      acquireProximityWakeLock(ctx)
    } else {
      releaseProximityWakeLock()
    }
  }

  private fun acquireProximityWakeLock(context: Context) {
    try {
      val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
      if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
        if (proximityWakeLock == null) {
          proximityWakeLock = pm.newWakeLock(
            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
            "OpenUI:ProximityScreenOff"
          ).apply {
            setReferenceCounted(false)
          }
        }
        if (proximityWakeLock?.isHeld == false) {
          proximityWakeLock?.acquire()
        }
      }
    } catch (_: Exception) {}
  }

  private fun releaseProximityWakeLock() {
    try {
      if (proximityWakeLock?.isHeld == true) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
          proximityWakeLock?.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
        } else {
          proximityWakeLock?.release()
        }
      }
    } catch (_: Exception) {
      try {
        if (proximityWakeLock?.isHeld == true) {
          proximityWakeLock?.release()
        }
      } catch (_: Exception) {}
    }
    proximityWakeLock = null
  }

  private fun playEndCallTone() {
    scope.launch(Dispatchers.Default) {
      try {
        val generator = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80)
        generator.startTone(ToneGenerator.TONE_PROP_PROMPT, 200)
        delay(260)
        generator.release()
      } catch (_: Exception) {}
    }
  }

  fun updateAudioState(audioState: CallAudioState) {
    val isMuted = audioState.isMuted
    val route = audioState.route
    val isSpeaker = route == CallAudioState.ROUTE_SPEAKER
    val isBt = route == CallAudioState.ROUTE_BLUETOOTH
    val btDevice = audioState.activeBluetoothDevice
    val btName = btDevice?.name

    val routeName = when {
      isBt -> btName ?: "Bluetooth гарнитура"
      isSpeaker -> "Динамик"
      route == CallAudioState.ROUTE_WIRED_HEADSET -> "Гарнитура"
      else -> "Разговорный динамик"
    }

    _activeCall.update { current ->
      current?.copy(
        isMuted = isMuted,
        isSpeakerOn = isSpeaker,
        audioRoute = route,
        audioRouteName = routeName,
        isBluetoothConnected = isBt,
        bluetoothDeviceName = btName
      )
    }
    updateProximitySensor(isSpeakerOn = isSpeaker, isBluetoothOn = isBt)
  }

  private fun handleCallStateChange(call: Call, state: Int) {
    if (dtmfTargetCall === call && state != Call.STATE_ACTIVE && dtmfToneJob?.isActive == true) {
      pendingDtmfDigits.clear()
      try { call.stopDtmfTone() } catch (error: Exception) {
        Log.w("InCallManager", "Unable to stop DTMF after call state changed", error)
      }
      dtmfToneJob?.cancel()
      dtmfToneJob = null
      dtmfTargetCall = null
      _activeCall.update {
        it?.copy(dtmfStatus = "Call is on hold or ended. Queued IVR keys were cancelled.")
      }
    }
    val activeState = _activeCall.value
    val context = callService ?: appContext

    if (state == Call.STATE_RINGING) {
      val incomingNumber = activeState?.number
      if (incomingNumber != null && com.worklyindia.aivoice.openuiphone.util.BlockedNumbers.isBlocked(context, incomingNumber)) {
        try {
          call.reject(false, null)
        } catch (_: Exception) {}
        _activeCall.value = null
        return
      }
      wasRingingBeforeDisconnect = true
      _activeCall.update { it?.copy(state = state) }
      // Floating "island" card over other apps when our activity is not visible.
      val isDeviceLocked = context?.let { ctx ->
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        km?.isKeyguardLocked == true
      } == true

      var overlayShown = false
      if (context != null && activeState != null && !isDeviceLocked && !AppVisibility.isForeground) {
        overlayShown = IncomingCallOverlay.showRinging(context, activeState)
      }

      // Bring the dialer UI to the front when the overlay can't be shown (lock
      // screen or no SYSTEM_ALERT_WINDOW). When our activity is visible the
      // in-app banner already shows the call, so we must not duplicate it.
      if (!overlayShown && !AppVisibility.isForeground) {
        context?.let { ctx ->
          try {
            val intent = Intent(ctx, com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity::class.java).apply {
              action = "ACTION_INCOMING_CALL"
              addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
              )
            }
            ctx.startActivity(intent)
          } catch (_: Exception) {}
        }
      }

      // Exactly one incoming UI at a time: no notification while our app shows
      // the banner, and a quiet (non heads-up) notification when the floating
      // island already handles the call.
      if (context != null && activeState != null && !AppVisibility.isForeground) {
        CallNotificationManager.showIncomingCallNotification(
          context = context,
          number = activeState.number,
          name = activeState.name,
          photoUri = activeState.photoUri,
          silent = overlayShown
        )
      }
    } else if (state == Call.STATE_DIALING || state == Call.STATE_CONNECTING) {
      _activeCall.update { it?.copy(state = state) }
      updateProximitySensor(
        isSpeakerOn = _activeCall.value?.isSpeakerOn ?: false,
        isBluetoothOn = _activeCall.value?.isBluetoothConnected ?: false
      )
      if (context != null && activeState != null) {
        CallNotificationManager.showActiveCallNotification(
          context = context,
          number = activeState.number,
          name = activeState.name,
          durationSec = 0L,
          statusLabel = "Набор номера..."
        )
      }
    } else if (state == Call.STATE_ACTIVE) {
      wasRingingBeforeDisconnect = false
      _activeCall.update { it?.copy(state = Call.STATE_ACTIVE) }
      // Once answered, dismiss the incoming floating card. Ongoing calls use
      // the persistent system call notification instead of a floating mini-window.
      IncomingCallOverlay.hide()
      startDurationTimer()
      acquireCpuWakeLock(context)
      updateProximitySensor(
        isSpeakerOn = _activeCall.value?.isSpeakerOn ?: false,
        isBluetoothOn = _activeCall.value?.isBluetoothConnected ?: false
      )
      if (context != null && activeState != null) {
        CallNotificationManager.showActiveCallNotification(
          context = context,
          number = activeState.number,
          name = activeState.name,
          durationSec = activeState.durationSeconds
        )
      }
    } else if (state == Call.STATE_HOLDING && currentCall === call) {
      _activeCall.update { it?.copy(state = Call.STATE_HOLDING) }
      val heldState = _activeCall.value
      if (heldState != null) {
        (callService ?: appContext)?.let { ctx ->
          CallNotificationManager.showActiveCallNotification(
            context = ctx,
            number = heldState.number,
            name = heldState.name,
            durationSec = heldState.durationSeconds,
            statusLabel = "On hold"
          )
        }
      }
    } else if (state == Call.STATE_DISCONNECTED) {
      // Play the end prompt only when the last live Telecom call has ended.
      // This avoids duplicate prompts when a conference has multiple Call objects.
      if (liveTelecomCalls().none { it !== call }) playEndCallTone()
      IncomingCallOverlay.hide()
      releaseProximityWakeLock()
      if (wasRingingBeforeDisconnect && context != null && activeState != null) {
        CallNotificationManager.showMissedCallNotification(
          context = context,
          number = activeState.number,
          name = activeState.name
        )
      } else if (context != null) {
        CallNotificationManager.cancelAllCallNotifications(context)
      }
      _activeCall.update { it?.copy(state = Call.STATE_DISCONNECTED) }
      scope.launch {
        delay(1200)
        endCallState()
      }
    }
  }

  fun isDefaultDialer(context: Context): Boolean {
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
        roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
      } else {
        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        telecomManager?.defaultDialerPackage == context.packageName
      }
    } catch (_: Exception) {
      false
    }
  }

  /** Keep the in-call UI reactive when Telecom adds, holds, removes or exposes mergeable calls. */
  private fun liveTelecomCalls(): List<Call> =
    runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList()).filter {
      it.state != Call.STATE_DISCONNECTED && it.state != Call.STATE_DISCONNECTING && it.state != Call.STATE_NEW
    }

  /** Count conference leaves once, rather than counting a conference parent and its children twice. */
  private fun conferenceParticipantCount(calls: List<Call>): Int {
    val live = calls.toSet()
    val roots = calls.filter { call ->
      val parent = runCatching { call.parent }.getOrNull()
      parent == null || parent !in live
    }
    fun countLeaves(call: Call): Int {
      val children = runCatching { call.children.filter { it in live } }.getOrDefault(emptyList())
      return if (children.isEmpty()) 1 else children.sumOf { countLeaves(it) }
    }
    return roots.sumOf { countLeaves(it) }.coerceAtLeast(if (calls.isEmpty()) 0 else 1)
  }

  private fun refreshCallTopology() {
    val liveCalls = liveTelecomCalls()
    val mergeAvailable = liveCalls.any { call ->
      call.state == Call.STATE_ACTIVE && runCatching { call.conferenceableCalls.isNotEmpty() }.getOrDefault(false)
    }
    _activeCall.update { current ->
      current?.copy(callCount = conferenceParticipantCount(liveCalls).coerceAtLeast(1), mergeAvailable = mergeAvailable)
    }
  }

  fun canSwapCalls(): Boolean {
    val liveCalls = runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList())
    return liveCalls.any { it.state == Call.STATE_ACTIVE } &&
      liveCalls.any { it.state == Call.STATE_HOLDING }
  }

  /** Switch the active and held SIM calls without disconnecting either participant. */
  fun swapCalls(context: Context): Boolean {
    val liveCalls = runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList())
    val active = liveCalls.firstOrNull { it.state == Call.STATE_ACTIVE }
    val held = liveCalls.firstOrNull { it.state == Call.STATE_HOLDING }
    if (active == null || held == null) {
      android.widget.Toast.makeText(context, "Two calls are not available to switch.", android.widget.Toast.LENGTH_LONG).show()
      return false
    }
    return try {
      active.hold()
      scope.launch {
        var waitedMs = 0
        while (active.state != Call.STATE_HOLDING && waitedMs < 2500) {
          delay(100)
          waitedMs += 100
        }
        if (active.state != Call.STATE_HOLDING) {
          android.widget.Toast.makeText(context, "The network could not hold the active call. No call was switched.", android.widget.Toast.LENGTH_LONG).show()
          return@launch
        }
        runCatching { held.unhold() }.onFailure { error ->
          Log.e("InCallManager", "Unable to resume held conference participant", error)
          runCatching { active.unhold() }
          android.widget.Toast.makeText(context, "Could not resume the other call. Restoring the previous call.", android.widget.Toast.LENGTH_LONG).show()
          return@launch
        }
        currentCall = held
        val number = held.details?.handle?.schemeSpecificPart.orEmpty()
        val (name, photo) = resolveContact(callService ?: appContext ?: context, number)
        _activeCall.update { previous ->
          (previous ?: ActiveCallState()).copy(
            number = number,
            name = name?.takeIf { it.isNotBlank() } ?: number,
            photoUri = photo,
            state = Call.STATE_ACTIVE
          )
        }
        refreshCallTopology()
      }
      true
    } catch (error: Exception) {
      Log.e("InCallManager", "Unable to switch SIM calls", error)
      android.widget.Toast.makeText(context, error.message ?: "Unable to switch calls.", android.widget.Toast.LENGTH_LONG).show()
      false
    }
  }

  fun canMergeCalls(): Boolean {
    val calls = runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList())
    return calls.any { call -> call.state == Call.STATE_ACTIVE && runCatching { call.conferenceableCalls.isNotEmpty() }.getOrDefault(false) }
  }

  fun mergeCalls(context: Context): Boolean {
    val calls = runCatching { callService?.calls.orEmpty() }.getOrDefault(emptyList())
    val active = calls.firstOrNull { it.state == Call.STATE_ACTIVE }
    if (active == null) {
      android.widget.Toast.makeText(context, "No active call is available to merge.", android.widget.Toast.LENGTH_LONG).show()
      return false
    }
    val other = runCatching { active.conferenceableCalls.firstOrNull() }.getOrNull()
    if (other == null) {
      android.widget.Toast.makeText(context, "Your SIM network has not enabled conference merge for these calls yet.", android.widget.Toast.LENGTH_LONG).show()
      return false
    }
    return runCatching {
      active.conference(other)
      android.widget.Toast.makeText(context, "Merge request sent to your mobile network.", android.widget.Toast.LENGTH_SHORT).show()
      true
    }.getOrElse { error ->
      Log.e("InCallManager", "Unable to merge calls", error)
      android.widget.Toast.makeText(context, error.message ?: "Could not merge these calls.", android.widget.Toast.LENGTH_LONG).show()
      false
    }
  }
  fun startAdditionalCall(context: Context, number: String) {
    val currentParticipants = conferenceParticipantCount(liveTelecomCalls())
    if (currentParticipants >= 3) {
      android.widget.Toast.makeText(context, "ChatWork supports up to 3 participants in one SIM conference call.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    if (number.trim().isBlank()) {
      android.widget.Toast.makeText(context, "Enter a phone number before adding a call.", android.widget.Toast.LENGTH_SHORT).show()
      return
    }
    val active = findActiveTelecomCall()
    val service = callService
    if (active == null || active.state != Call.STATE_ACTIVE) {
      android.widget.Toast.makeText(context, "An active connected call is required to add another call.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    if (service == null || !runCatching { service.canAddCall() }.getOrDefault(false)) {
      android.widget.Toast.makeText(context, "Your phone or SIM network cannot add another call right now.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    if (!isDefaultDialer(context)) {
      android.widget.Toast.makeText(context, "Set ChatWork as the default Phone app before adding a call.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      android.widget.Toast.makeText(context, "Phone permission is required to add a call.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    if (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager == null) {
      android.widget.Toast.makeText(context, "Android Telecom is unavailable.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    val capabilities = active.details?.callCapabilities ?: 0
    val holdCapabilities = Call.Details.CAPABILITY_HOLD or Call.Details.CAPABILITY_SUPPORT_HOLD
    val canHold = (capabilities and holdCapabilities) != 0
    if (!canHold) {
      android.widget.Toast.makeText(context, "The active call or SIM network does not support call hold/add-call.", android.widget.Toast.LENGTH_LONG).show()
      return
    }
    // Ask Telecom to hold the first call before requesting the second call.
    // Telecom then manages the two-call state and the SIM/account selection.
    try {
      active.hold()
      scope.launch {
        var waitedMs = 0
        while (active.state != Call.STATE_HOLDING && waitedMs < 2500) {
          delay(100)
          waitedMs += 100
        }
        if (active.state != Call.STATE_HOLDING) {
          android.widget.Toast.makeText(context, "The network did not place the current call on hold. Second call was not started.", android.widget.Toast.LENGTH_LONG).show()
          return@launch
        }
        startOutgoingCall(context, number, null, heldCallToRestore = active)
      }
    } catch (error: Exception) {
      Log.e("InCallManager", "Unable to hold current call before add-call", error)
      android.widget.Toast.makeText(context, error.message ?: "Unable to hold the current call.", android.widget.Toast.LENGTH_LONG).show()
    }
  }

  fun startOutgoingCall(context: Context, number: String, name: String?, photoUri: String? = null, heldCallToRestore: Call? = null) {
    try {
      val cleanNum = number.trim()
      if (cleanNum.isBlank()) return

      val (resolvedName, resolvedPhoto) = resolveContact(context, cleanNum)
      val displayName = name ?: resolvedName ?: cleanNum
      val finalPhoto = photoUri ?: resolvedPhoto

      pendingName = displayName
      pendingPhotoUri = finalPhoto
      wasRingingBeforeDisconnect = false

      val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
      val hasCallPermission = ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.CALL_PHONE
      ) == android.content.pm.PackageManager.PERMISSION_GRANTED

      val isDefault = isDefaultDialer(context)
      if (!isDefault) {
        if (context is OpenUiPhoneActivity) {
          context.requestDefaultDialerRole(forcePrompt = true)
        } else {
          appContext?.let { ctx ->
            val mainIntent = Intent(ctx, OpenUiPhoneActivity::class.java).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(mainIntent)
          }
        }
        android.widget.Toast.makeText(
          context,
          "Для совершения вызовов установите Open UI приложением по умолчанию",
          android.widget.Toast.LENGTH_LONG
        ).show()
        return
      }

      if (!hasCallPermission) {
        android.widget.Toast.makeText(context, "Phone permission is required to place the call.", android.widget.Toast.LENGTH_LONG).show()
        return
      }
      if (telecomManager == null) {
        android.widget.Toast.makeText(context, "Android Telecom is unavailable.", android.widget.Toast.LENGTH_LONG).show()
        return
      }

      _activeCall.value = ActiveCallState(
        number = cleanNum,
        name = displayName,
        photoUri = finalPhoto,
        state = Call.STATE_DIALING
      )

      val uri = Uri.fromParts("tel", cleanNum, null)
      val extras = android.os.Bundle().apply {
        putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
        heldCallToRestore?.details?.accountHandle?.let { account ->
          putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
        }
      }
      CallNotificationManager.showActiveCallNotification(
        context = context,
        number = cleanNum,
        name = displayName,
        durationSec = 0L,
        statusLabel = "Набор номера..."
      )
      acquireCpuWakeLock(context)
      telecomManager.placeCall(uri, extras)
    } catch (e: Exception) {
      Log.e("InCallManager", "Failed to start outgoing call: ${e.message}", e)
      heldCallToRestore?.takeIf { it.state == Call.STATE_HOLDING }?.let { held ->
        runCatching { held.unhold() }.onFailure { Log.e("InCallManager", "Unable to restore the original call after add-call failure", it) }
      }
      android.widget.Toast.makeText(context, e.message ?: "Unable to place call.", android.widget.Toast.LENGTH_LONG).show()
      endCallState()
    }
  }

  private fun startDurationTimer() {
    timerJob?.cancel()
    timerJob = scope.launch {
      while (_activeCall.value?.state == Call.STATE_ACTIVE) {
        delay(1000)
        val current = _activeCall.value ?: break
        val newDuration = current.durationSeconds + 1
        _activeCall.value = current.copy(durationSeconds = newDuration)


        val notifContext = callService ?: appContext
        notifContext?.let { ctx ->
          CallNotificationManager.showActiveCallNotification(
            context = ctx,
            number = current.number,
            name = current.name,
            durationSec = newDuration
          )
        }
      }
    }
  }

  fun toggleMute(): Boolean {
    val service = callService ?: return false
    if (findActiveTelecomCall() == null) return false
    val currentMuted = _activeCall.value?.isMuted ?: false
    val newMuted = !currentMuted
    return try {
      service.setMuted(newMuted)
      _activeCall.update { it?.copy(isMuted = newMuted) }
      Log.i("InCallManager", "Call mute changed: muted=$newMuted")
      true
    } catch (error: Exception) {
      Log.e("InCallManager", "Unable to change call mute state", error)
      false
    }
  }

  fun toggleSpeaker(): Boolean {
    val service = callService ?: return false
    if (findActiveTelecomCall() == null) return false
    if (Build.VERSION.SDK_INT >= 34) {
      val currentType = currentCallEndpoint?.endpointType
        ?: runCatching { service.currentCallEndpoint.endpointType }.getOrNull()
      val targetType = if (currentType == CallEndpoint.TYPE_SPEAKER) CallEndpoint.TYPE_EARPIECE else CallEndpoint.TYPE_SPEAKER
      if (requestCallEndpoint(targetType)) return true
    }
    val currentRoute = runCatching { service.callAudioState?.route }.getOrNull()
      ?: _activeCall.value?.audioRoute
      ?: CallAudioState.ROUTE_EARPIECE
    val newSpeaker = currentRoute != CallAudioState.ROUTE_SPEAKER
    val route = if (newSpeaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE
    return try {
      service.setAudioRoute(route)
      _activeCall.update {
        it?.copy(
          isSpeakerOn = newSpeaker,
          audioRoute = route,
          audioRouteName = if (newSpeaker) "Speaker" else "Earpiece"
        )
      }
      updateProximitySensor(
        isSpeakerOn = newSpeaker,
        isBluetoothOn = _activeCall.value?.isBluetoothConnected ?: false
      )
      Log.i("InCallManager", "Call audio route requested: route=$route")
      true
    } catch (error: Exception) {
      Log.e("InCallManager", "Unable to change call audio route", error)
      false
    }
  }

  fun setAudioRoute(route: Int) {
    val endpointType = when (route) {
      CallAudioState.ROUTE_SPEAKER -> CallEndpoint.TYPE_SPEAKER
      CallAudioState.ROUTE_BLUETOOTH -> CallEndpoint.TYPE_BLUETOOTH
      CallAudioState.ROUTE_WIRED_HEADSET -> CallEndpoint.TYPE_WIRED_HEADSET
      else -> CallEndpoint.TYPE_EARPIECE
    }
    if (Build.VERSION.SDK_INT >= 34 && requestCallEndpoint(endpointType)) return
    try {
      callService?.setAudioRoute(route)
    } catch (_: Exception) {}
    val isSpk = route == CallAudioState.ROUTE_SPEAKER
    val isBt = route == CallAudioState.ROUTE_BLUETOOTH
    updateProximitySensor(isSpeakerOn = isSpk, isBluetoothOn = isBt)
  }

  /**
   * Prefer Telecom's live call list over the last Call received by onCallAdded().
   * A held/incoming second call can otherwise replace currentCall while another
   * call is the one the user is actively navigating through an IVR menu.
   */
  private fun findActiveTelecomCall(): Call? {
    val serviceCalls = try {
      callService?.calls.orEmpty()
    } catch (e: Exception) {
      Log.w("InCallManager", "Unable to read Telecom call list", e)
      emptyList()
    }
    return serviceCalls.firstOrNull { it.state == Call.STATE_ACTIVE }
      ?: currentCall?.takeIf { it.state == Call.STATE_ACTIVE }
  }

  fun sendDtmfDigit(digit: Char) {
    if (digit !in "0123456789*#") return
    val call = findActiveTelecomCall()
    if (call == null) {
      val states = try {
        callService?.calls.orEmpty().joinToString(",") { it.state.toString() }
      } catch (_: Exception) {
        "unavailable"
      }
      Log.w("InCallManager", "DTMF not sent: no active Telecom call; trackedCallState=" +
        currentCall?.state + ", serviceCallStates=" + states)
      _activeCall.update { it?.copy(dtmfStatus = "No active SIM call — key not sent") }
      appContext?.let { ctx ->
        android.widget.Toast.makeText(ctx, "Call is not active. IVR digit was not sent.", android.widget.Toast.LENGTH_SHORT).show()
      }
      return
    }

    // Do not silently queue a key for the previous call if Telecom switches the
    // active call while a tone sequence is still being drained.
    if (dtmfToneJob?.isActive == true && dtmfTargetCall !== call) {
      _activeCall.update {
        it?.copy(dtmfStatus = "Call changed. Key " + digit + " was not sent; tap it again on the active call.")
      }
      Log.w("InCallManager", "DTMF rejected because active Telecom call changed before the previous sequence finished")
      return
    }

    currentCall = call
    _activeCall.update { current ->
      current?.copy(dtmfDigits = current.dtmfDigits + digit, dtmfStatus = "Sending IVR key " + digit + "…")
    }
    pendingDtmfDigits.add(digit)
    if (dtmfToneJob?.isActive == true) return

    dtmfTargetCall = call
    dtmfToneJob = scope.launch {
      while (pendingDtmfDigits.isNotEmpty()) {
        val targetCall = dtmfTargetCall ?: break
        if (targetCall.state != Call.STATE_ACTIVE) {
          val discardedCount = pendingDtmfDigits.size
          pendingDtmfDigits.clear()
          _activeCall.update {
            it?.copy(dtmfStatus = "Call is no longer active. " + discardedCount + " queued IVR key(s) were not sent.")
          }
          Log.w("InCallManager", "DTMF queue discarded because its target call is no longer active")
          break
        }

        currentCall = targetCall
        val nextDigit = pendingDtmfDigits.removeAt(0)
        var telecomAcceptedToneRequest = false
        try {
          targetCall.playDtmfTone(nextDigit)
          telecomAcceptedToneRequest = true
          val audioManager = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
          val dtmfVolume = runCatching { audioManager?.getStreamVolume(AudioManager.STREAM_DTMF) }.getOrNull()
          val dtmfMaxVolume = runCatching { audioManager?.getStreamMaxVolume(AudioManager.STREAM_DTMF) }.getOrNull()
          val localDtmfSetting = appContext?.let { ctx ->
            runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.DTMF_TONE_WHEN_DIALING, 1) }.getOrNull()
          }
          Log.i("InCallManager", "DTMF play request issued: digit=" + nextDigit +
            ", callState=" + targetCall.state +
            ", callCapabilities=" + targetCall.details?.callCapabilities +
            ", phoneAccount=" + targetCall.details?.accountHandle?.id +
            ", telecomCallCount=" + runCatching { callService?.calls?.size }.getOrNull() +
            ", audioMode=" + runCatching { audioManager?.mode }.getOrNull() +
            ", audioRoute=" + _activeCall.value?.audioRouteName +
            ", speakerOn=" + _activeCall.value?.isSpeakerOn +
            ", bluetoothOn=" + _activeCall.value?.isBluetoothConnected +
            ", dtmfStreamVolume=" + dtmfVolume + "/" + dtmfMaxVolume +
            ", systemDtmfToneSetting=" + localDtmfSetting)
          _activeCall.update { it?.copy(dtmfStatus = "Sending IVR key " + nextDigit + "…") }
          delay(DTMF_TONE_DURATION_MS)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          Log.e("InCallManager", "DTMF play request failed for digit " + nextDigit, error)
          _activeCall.update { it?.copy(dtmfStatus = "Key " + nextDigit + " could not be sent: Android Telecom rejected the tone request.") }
        } finally {
          // Android requires a matching stop for every play request, and the
          // stop must be issued before the next digit begins.
          try {
            targetCall.stopDtmfTone()
            Log.i("InCallManager", "DTMF stop requested: " + nextDigit)
            if (telecomAcceptedToneRequest && dtmfTargetCall === targetCall && targetCall.state == Call.STATE_ACTIVE) {
              _activeCall.update {
                it?.copy(dtmfStatus = "Key " + nextDigit + " pressed · Android Telecom tone request returned. IVR response is not available to ChatWork.")
              }
            }
          } catch (error: Exception) {
            Log.e("InCallManager", "DTMF stop failed for digit " + nextDigit, error)
            if (dtmfTargetCall === targetCall && targetCall.state == Call.STATE_ACTIVE) {
              _activeCall.update {
                it?.copy(dtmfStatus = "Key " + nextDigit + " tone could not be stopped cleanly. Check the IVR before retrying.")
              }
            }
          }
        }
        delay(DTMF_INTER_DIGIT_GAP_MS)
      }
      if (pendingDtmfDigits.isNotEmpty()) {
        Log.w("InCallManager", "Discarding queued DTMF: no active Telecom call remains")
        pendingDtmfDigits.clear()
      }
      dtmfToneJob = null
      dtmfTargetCall = null
    }
  }

  fun clearDtmfDigits() {
    pendingDtmfDigits.clear()
    if (dtmfToneJob?.isActive == true) {
      try { dtmfTargetCall?.stopDtmfTone() } catch (_: Exception) {}
      dtmfToneJob?.cancel()
      dtmfToneJob = null
      dtmfTargetCall = null
    }
    _activeCall.update { current -> current?.copy(dtmfDigits = "", dtmfStatus = "") }
  }

  fun answerCall() {
    val ringingCall = try { callService?.calls?.firstOrNull { it.state == Call.STATE_RINGING } } catch (_: Exception) { null }
      ?: currentCall?.takeIf { it.state == Call.STATE_RINGING }
    try {
      (ringingCall ?: currentCall)?.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
    } catch (_: Exception) {}
    _activeCall.update { current ->
      current?.copy(state = Call.STATE_ACTIVE)
    }
    acquireCpuWakeLock(callService)
    updateProximitySensor(
      isSpeakerOn = _activeCall.value?.isSpeakerOn ?: false,
      isBluetoothOn = _activeCall.value?.isBluetoothConnected ?: false
    )
    val activeState = _activeCall.value
    callService?.let { ctx ->
      if (activeState != null) {
        CallNotificationManager.showActiveCallNotification(
          context = ctx,
          number = activeState.number,
          name = activeState.name,
          durationSec = activeState.durationSeconds,
          statusLabel = "Разговор (00:00)"
        )
      }
    }
    startDurationTimer()
  }

  fun rejectCall() {
    // The Telecom STATE_DISCONNECTED callback owns the single end-call prompt.
    val ringingCall = try { callService?.calls?.firstOrNull { it.state == Call.STATE_RINGING } } catch (_: Exception) { null }
      ?: currentCall
    releaseProximityWakeLock()
    callService?.let { CallNotificationManager.cancelIncomingNotification(it) }
    appContext?.let { CallNotificationManager.cancelIncomingNotification(it) }
    try {
      ringingCall?.reject(false, null)
    } catch (_: Exception) {
      try {
        ringingCall?.disconnect()
      } catch (_: Exception) {}
    }
    IncomingCallOverlay.hide()
    _activeCall.value = null
    scope.launch {
      delay(400)
      endCallState()
    }
  }

  fun endCall() {
    // Avoid playing here as well as in STATE_DISCONNECTED; Telecom callback plays it once.
    releaseProximityWakeLock()
    val callToEnd = findActiveTelecomCall() ?: currentCall
    try {
      callToEnd?.disconnect()
    } catch (_: Exception) {}
    _activeCall.update { it?.copy(state = Call.STATE_DISCONNECTED) }
    scope.launch {
      delay(1200)
      endCallState()
    }
  }

  private fun endCallState() {
    callService?.let {
      if (it is CallService) {
        it.stopCallForeground()
      }
      CallNotificationManager.cancelAllCallNotifications(it)
    }
    appContext?.let {
      CallNotificationManager.cancelAllCallNotifications(it)
    }
    releaseCpuWakeLock()
    releaseProximityWakeLock()
    timerJob?.cancel()
    timerJob = null
    // Never allow digits queued for a finished call to leak into the next call.
    pendingDtmfDigits.clear()
    dtmfToneJob?.cancel()
    dtmfToneJob = null
    dtmfTargetCall = null
    try { currentCall?.stopDtmfTone() } catch (_: Exception) {}
    currentCall = null
    wasRingingBeforeDisconnect = false
    _activeCall.value = null
  }
}
