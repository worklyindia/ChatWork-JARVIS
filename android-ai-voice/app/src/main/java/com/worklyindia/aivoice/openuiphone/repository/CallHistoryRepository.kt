package com.worklyindia.aivoice.openuiphone.repository

import android.content.Context
import android.provider.CallLog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class ContactCallHistoryEntry(
  val id: Long,
  val typeLabel: String,
  val isMissed: Boolean,
  val dateLabel: String,
  val timeLabel: String,
  val durationLabel: String
)

/**
 * Call history for a single phone number, used by the contact card. Numbers are
 * compared by their last 9 digits, so "8 (999) 123-45-67" matches "+79991234567".
 */
object CallHistoryRepository {

  fun loadForNumber(context: Context, number: String, limit: Int = 200): List<ContactCallHistoryEntry> {
    val target = digits(number).takeLast(9)
    if (target.length < 5) return emptyList()

    val result = mutableListOf<ContactCallHistoryEntry>()
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    val dateFormat = SimpleDateFormat("d MMMM yyyy", Locale("ru"))

    val now = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }

    try {
      context.contentResolver.query(
        CallLog.Calls.CONTENT_URI,
        arrayOf(
          CallLog.Calls._ID,
          CallLog.Calls.NUMBER,
          CallLog.Calls.TYPE,
          CallLog.Calls.DATE,
          CallLog.Calls.DURATION
        ),
        null,
        null,
        "${CallLog.Calls.DATE} DESC"
      )?.use { cursor ->
        val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
        val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
        val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
        val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
        val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

        while (cursor.moveToNext() && result.size < limit) {
          val rawNumber = if (numIdx >= 0) cursor.getString(numIdx) ?: "" else ""
          val candidate = digits(rawNumber).takeLast(9)
          if (candidate != target) continue

          val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE
          val timestamp = if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()
          val duration = if (durIdx >= 0) cursor.getLong(durIdx) else 0L

          val date = Calendar.getInstance().apply { timeInMillis = timestamp }
          val dateLabel = when {
            sameDay(now, date) -> "Сегодня"
            sameDay(yesterday, date) -> "Вчера"
            else -> dateFormat.format(date.time)
          }

          result.add(
            ContactCallHistoryEntry(
              id = if (idIdx >= 0) cursor.getLong(idIdx) else timestamp,
              typeLabel = when (type) {
                CallLog.Calls.INCOMING_TYPE -> "Входящий"
                CallLog.Calls.OUTGOING_TYPE -> "Исходящий"
                CallLog.Calls.MISSED_TYPE -> "Пропущенный"
                CallLog.Calls.REJECTED_TYPE -> "Отклонённый"
                CallLog.Calls.BLOCKED_TYPE -> "Заблокированный"
                else -> "Вызов"
              },
              isMissed = type == CallLog.Calls.MISSED_TYPE || type == CallLog.Calls.REJECTED_TYPE ||
                type == CallLog.Calls.BLOCKED_TYPE,
              dateLabel = dateLabel,
              timeLabel = timeFormat.format(date.time),
              durationLabel = formatDuration(duration)
            )
          )
        }
      }
    } catch (_: Exception) {}

    return result
  }

  private fun formatDuration(seconds: Long): String {
    if (seconds <= 0) return ""
    val minutes = seconds / 60
    val rest = seconds % 60
    return if (minutes > 0) "$minutes мин $rest сек" else "$rest сек"
  }

  private fun digits(value: String): String = value.filter { it.isDigit() }

  private fun sameDay(first: Calendar, second: Calendar): Boolean {
    return first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
      first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
  }
}
