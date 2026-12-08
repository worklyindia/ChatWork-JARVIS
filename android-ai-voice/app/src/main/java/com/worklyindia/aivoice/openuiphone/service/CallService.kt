package com.worklyindia.aivoice.openuiphone.service

import android.app.Notification
import android.content.pm.ServiceInfo
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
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
