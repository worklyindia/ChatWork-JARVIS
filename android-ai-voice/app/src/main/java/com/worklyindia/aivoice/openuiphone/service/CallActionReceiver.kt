package com.worklyindia.aivoice.openuiphone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallActionReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
      ACTION_RESTORE_ACTIVE_NOTIFICATION -> {
        val active = InCallManager.activeCall.value
        if (active != null && active.state in setOf(
            android.telecom.Call.STATE_ACTIVE,
            android.telecom.Call.STATE_DIALING,
            android.telecom.Call.STATE_CONNECTING,
            android.telecom.Call.STATE_HOLDING
          )
        ) {
          CallNotificationManager.showActiveCallNotification(
            context = context,
            number = active.number,
            name = active.name,
            durationSec = active.durationSeconds,
            statusLabel = if (active.state == android.telecom.Call.STATE_HOLDING) "On hold" else null
          )
        }
      }
      ACTION_ANSWER -> {
        InCallManager.answerCall()
        try {
          val activityIntent = Intent(context, com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = "ACTION_ANSWER_CALL"
          }
          context.startActivity(activityIntent)
        } catch (_: Exception) {}
      }
      ACTION_REJECT -> {
        CallNotificationManager.cancelIncomingNotification(context)
        InCallManager.rejectCall()
      }
      ACTION_TOGGLE_SPEAKER -> {
        if (InCallManager.toggleSpeaker()) {
          refreshActiveCallNotification(context)
        } else {
          android.widget.Toast.makeText(context, "Call audio service is unavailable. Reopen the ChatWork call screen.", android.widget.Toast.LENGTH_SHORT).show()
        }
      }
      ACTION_TOGGLE_MUTE -> {
        if (InCallManager.toggleMute()) {
          refreshActiveCallNotification(context)
        } else {
          android.widget.Toast.makeText(context, "Call audio service is unavailable. Reopen the ChatWork call screen.", android.widget.Toast.LENGTH_SHORT).show()
        }
      }
      ACTION_END -> {
        CallNotificationManager.cancelActiveNotification(context)
        InCallManager.endCall()
      }
      ACTION_CALLBACK -> {
        val number = intent.getStringExtra("EXTRA_NUMBER") ?: ""
        val name = intent.getStringExtra("EXTRA_NAME")
        if (number.isNotBlank()) {
          InCallManager.startOutgoingCall(context, number, name)
        }
      }
    }
  }

  private fun refreshActiveCallNotification(context: Context) {
    val call = InCallManager.activeCall.value ?: return
    CallNotificationManager.showActiveCallNotification(context, call.number, call.name, call.durationSeconds)
  }

  companion object {
    const val ACTION_RESTORE_ACTIVE_NOTIFICATION = "com.worklyindia.aivoice.openuiphone.ACTION_RESTORE_ACTIVE_NOTIFICATION"
    const val ACTION_TOGGLE_SPEAKER = "com.worklyindia.aivoice.openuiphone.ACTION_TOGGLE_SPEAKER"
    const val ACTION_TOGGLE_MUTE = "com.worklyindia.aivoice.openuiphone.ACTION_TOGGLE_MUTE"
    const val ACTION_ANSWER = "com.worklyindia.aivoice.openuiphone.ACTION_ANSWER_CALL"
    const val ACTION_REJECT = "com.worklyindia.aivoice.openuiphone.ACTION_REJECT_CALL"
    const val ACTION_END = "com.worklyindia.aivoice.openuiphone.ACTION_END_CALL"
    const val ACTION_CALLBACK = "com.worklyindia.aivoice.openuiphone.ACTION_CALLBACK_CALL"
  }
}
