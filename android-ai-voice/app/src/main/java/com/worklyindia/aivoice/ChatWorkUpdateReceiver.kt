package com.worklyindia.aivoice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ChatWorkUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            context.getSharedPreferences("chatwork_native_update", Context.MODE_PRIVATE)
                .edit().putBoolean("update_completed_pending", true).apply()
        }
    }
}
