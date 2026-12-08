package com.worklyindia.aivoice.openuiphone.service

import android.app.Notification
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService
import android.util.Log

class CallService : InCallService() {

  override fun onCallAdded(call: Call) {
    super.onCallAdded(call)
    InCallManager.onCallAdded(this, call)
  }

  override fun onCallRemoved(call: Call) {
    super.onCallRemoved(call)
    InCallManager.onCallRemoved(call)
    if (calls.isEmpty()) {
      stopCallForeground()
      InCallManager.unregisterCallService()
    }
  }

  override fun onCallAudioStateChanged(audioState: CallAudioState) {
    super.onCallAudioStateChanged(audioState)
    InCallManager.updateAudioState(audioState)
  }

  override fun onAvailableCallEndpointsChanged(availableEndpoints: MutableList<CallEndpoint>) {
    super.onAvailableCallEndpointsChanged(availableEndpoints)
    InCallManager.updateAvailableCallEndpoints(availableEndpoints)
  }

  override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
    super.onCallEndpointChanged(callEndpoint)
    InCallManager.updateCallEndpoint(callEndpoint)
  }

  override fun onMuteStateChanged(isMuted: Boolean) {
    super.onMuteStateChanged(isMuted)
    InCallManager.updateMuteState(isMuted)
  }

  override fun onBringToForeground(showDialpad: Boolean) {
    super.onBringToForeground(showDialpad)
    // Telecom asks the selected default dialer to foreground its in-call UI.
    // Reopen the ChatWork call activity instead of showing a floating mini-call card.
    runCatching {
      val intent = Intent(this, com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity::class.java).apply {
        action = "ACTION_SHOW_ACTIVE_CALL"
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra("SHOW_CALL_DIALPAD", showDialpad)
      }
      startActivity(intent)
    }.onFailure { Log.e("CallService", "Unable to foreground ChatWork call screen", it) }
  }

  fun startCallForeground(notification: Notification) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(
          CallNotificationManager.ACTIVE_NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
        )
      } else {
        startForeground(CallNotificationManager.ACTIVE_NOTIFICATION_ID, notification)
      }
    } catch (e: Exception) {
      Log.e("CallService", "Failed to start foreground service: ${e.message}")
    }
  }

  fun stopCallForeground() {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        stopForeground(STOP_FOREGROUND_REMOVE)
      } else {
        @Suppress("DEPRECATION")
        stopForeground(true)
      }
    } catch (_: Exception) {}
  }

  override fun onDestroy() {
    // Do not remove the ongoing-call notification just because Android is
    // recreating/unbinding the InCallService while Telecom still owns a call.
    val callStillExists = runCatching { calls.isNotEmpty() }.getOrDefault(false)
    super.onDestroy()
    if (!callStillExists) {
      stopCallForeground()
    } else {
      Log.w("CallService", "InCallService destroyed while Telecom call remains; preserving call notification.")
    }
    InCallManager.unregisterCallService()
  }
}
