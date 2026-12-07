package com.worklyindia.aivoice.openuiphone.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony

object SmsHelper {

  /**
   * Opens the SMS conversation with [rawNumber] in the default SMS app.
   *
   * The number is inserted into the URI as-is: encoding it (e.g. turning "+" into
   * "%2B") makes most SMS apps unable to resolve the thread, so they open their
   * main screen instead of the conversation with this contact.
   */
  fun openSmsConversation(context: Context, rawNumber: String, body: String = "") {
    val cleanNumber = normalize(rawNumber)
    if (cleanNumber.isEmpty()) return

    val defaultSmsPackage = try {
      Telephony.Sms.getDefaultSmsPackage(context)
        ?: Settings.Secure.getString(context.contentResolver, "sms_default_application")
    } catch (_: Exception) {
      null
    }

    val candidates = mutableListOf<Intent>()

    if (!defaultSmsPackage.isNullOrBlank()) {
      candidates.add(
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleanNumber")).apply {
          setPackage(defaultSmsPackage)
          putExtra("address", cleanNumber)
          putExtra("sms_body", body)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      )
    }

    candidates.add(
      Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleanNumber")).apply {
        putExtra("address", cleanNumber)
        putExtra("sms_body", body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    )

    candidates.add(
      Intent(Intent.ACTION_SENDTO, Uri.parse("sms:$cleanNumber")).apply {
        putExtra("address", cleanNumber)
        putExtra("sms_body", body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    )

    candidates.add(
      Intent(Intent.ACTION_VIEW, Uri.parse("sms:$cleanNumber")).apply {
        putExtra("address", cleanNumber)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    )

    for (intent in candidates) {
      try {
        context.startActivity(intent)
        return
      } catch (_: Exception) {}
    }
  }

  private fun normalize(rawNumber: String): String {
    return rawNumber.trim().filterIndexed { index, c ->
      c.isDigit() || (index == 0 && c == '+')
    }
  }
}
