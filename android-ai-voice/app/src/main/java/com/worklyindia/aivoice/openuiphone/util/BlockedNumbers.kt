package com.worklyindia.aivoice.openuiphone.util

import android.content.Context

/**
 * Tiny on-device block list. Nothing is sent anywhere: numbers are stored in the
 * app's private SharedPreferences and used to auto-reject incoming calls from
 * blocked contacts while the app is the default dialer.
 *
 * Numbers are compared by their canonical form (last 10 digits), so "+7 (999)
 * 123-45-67" and "89991234567" are treated as the same subscriber.
 */
object BlockedNumbers {
  private const val PREFS = "openui_blocked_numbers"
  private const val KEY = "blocked_numbers"

  fun canonical(number: String): String {
    val digits = number.filter { it.isDigit() }
    if (digits.isEmpty()) return ""
    return if (digits.length > 10) digits.takeLast(10) else digits
  }

  private fun blockedSet(context: Context): Set<String> {
    return try {
      context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getStringSet(KEY, emptySet()) ?: emptySet()
    } catch (_: Exception) {
      emptySet()
    }
  }

  private fun store(context: Context, values: Set<String>) {
    try {
      context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putStringSet(KEY, values)
        .apply()
    } catch (_: Exception) {}
  }

  private fun matches(stored: String, target: String): Boolean {
    if (stored.isEmpty() || target.isEmpty()) return false
    if (stored == target) return true
    if (stored.length >= 7 && target.length >= 7) {
      return stored.endsWith(target) || target.endsWith(stored)
    }
    return false
  }

  fun isBlocked(context: Context?, number: String?): Boolean {
    if (context == null || number.isNullOrBlank()) return false
    val target = canonical(number)
    if (target.length < 5) return false
    return blockedSet(context).any { matches(it, target) }
  }

  fun setBlocked(context: Context, number: String, blocked: Boolean) {
    val target = canonical(number)
    if (target.length < 5) return
    val current = blockedSet(context).toMutableSet()
    current.removeAll { matches(it, target) }
    if (blocked) current.add(target)
    store(context, current)
  }

  /** Returns true when the number is blocked after toggling. */
  fun toggle(context: Context, number: String): Boolean {
    val blocked = !isBlocked(context, number)
    setBlocked(context, number, blocked)
    return blocked
  }
}
