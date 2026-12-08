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

  companion object {
    const val ACTION_ANSWER = "com.worklyindia.aivoice.openuiphone.ACTION_ANSWER_CALL"
    const val ACTION_REJECT = "com.worklyindia.aivoice.openuiphone.ACTION_REJECT_CALL"
    const val ACTION_END = "com.worklyindia.aivoice.openuiphone.ACTION_END_CALL"
    const val ACTION_CALLBACK = "com.worklyindia.aivoice.openuiphone.ACTION_CALLBACK_CALL"
  }
}
