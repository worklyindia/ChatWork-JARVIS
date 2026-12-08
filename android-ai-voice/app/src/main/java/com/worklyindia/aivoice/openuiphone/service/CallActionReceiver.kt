package com.worklyindia.aivoice.openuiphone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallActionReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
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
        InCallManager.toggleSpeaker()
        refreshActiveCallNotification(context)
      }
      ACTION_TOGGLE_MUTE -> {
        InCallManager.toggleMute()
        refreshActiveCallNotification(context)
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
    const val ACTION_TOGGLE_SPEAKER = "com.worklyindia.aivoice.openuiphone.ACTION_TOGGLE_SPEAKER"
    const val ACTION_TOGGLE_MUTE = "com.worklyindia.aivoice.openuiphone.ACTION_TOGGLE_MUTE"
    const val ACTION_ANSWER = "com.worklyindia.aivoice.openuiphone.ACTION_ANSWER_CALL"
    const val ACTION_REJECT = "com.worklyindia.aivoice.openuiphone.ACTION_REJECT_CALL"
    const val ACTION_END = "com.worklyindia.aivoice.openuiphone.ACTION_END_CALL"
    const val ACTION_CALLBACK = "com.worklyindia.aivoice.openuiphone.ACTION_CALLBACK_CALL"
  }
}
