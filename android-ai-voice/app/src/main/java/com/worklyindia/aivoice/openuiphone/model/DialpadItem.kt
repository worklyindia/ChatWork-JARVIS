package com.worklyindia.aivoice.openuiphone.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.worklyindia.aivoice.R

@Immutable
data class DialpadButtonData(
  val digit: String,
  val latinT9: String = "",
  val cyrillicT9: String = "",
  val symbol: String = "",
  val isVoicemail: Boolean = false
) {
  companion object {
    val defaultGrid: List<DialpadButtonData> = listOf(
      DialpadButtonData(digit = "1", isVoicemail = true),
      DialpadButtonData(digit = "2", latinT9 = "ABC", cyrillicT9 = "АБВГ"),
      DialpadButtonData(digit = "3", latinT9 = "DEF", cyrillicT9 = "ДЕЁЖЗ"),
      DialpadButtonData(digit = "4", latinT9 = "GHI", cyrillicT9 = "ИЙКЛ"),
      DialpadButtonData(digit = "5", latinT9 = "JKL", cyrillicT9 = "МНОП"),
      DialpadButtonData(digit = "6", latinT9 = "MNO", cyrillicT9 = "РСТУ"),
      DialpadButtonData(digit = "7", latinT9 = "PQRS", cyrillicT9 = "ФХЦЧ"),
      DialpadButtonData(digit = "8", latinT9 = "TUV", cyrillicT9 = "ШЩЪЫ"),
      DialpadButtonData(digit = "9", latinT9 = "WXYZ", cyrillicT9 = "ЬЭЮЯ"),
      DialpadButtonData(digit = "*"),
      DialpadButtonData(digit = "0", symbol = "+"),
      DialpadButtonData(digit = "#")
    )
  }
}

enum class DialerTab(@StringRes val titleRes: Int) {
  DIALPAD(R.string.opui_tab_keypad),
  RECENTS(R.string.opui_tab_recents),
  CONTACTS(R.string.opui_tab_contacts)
}

@Immutable
data class RecentCall(
  val id: Long,
  val name: String,
  val number: String,
  val time: String,
  val dateGroup: String = "Вчера",
  val count: Int = 1,
  val callTypeDetails: String = "Входящий вызов, 0 мин. 40 сек.",
  val phoneType: String = "Мобильный телефон",
  val isIncoming: Boolean = true,
  val isMissed: Boolean = false,
  val photoUri: String? = null
) {
  val displayName: String
    get() = if (count > 1) "$name ($count)" else name

  val initial: String
    get() = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
}

@Immutable
data class ContactItem(
  val id: Long,
  val name: String,
  val number: String,
  val isFavorite: Boolean = false,
  val photoUri: String? = null,
  val phoneType: String = "Мобильный телефон"
) {
  val initials: String
    get() = name
      .split(" ")
      .mapNotNull { it.firstOrNull()?.uppercaseChar()?.toString() }
      .take(2)
      .joinToString("")
}

@Immutable
sealed class CallStatus {
  object Idle : CallStatus()
  data class Calling(val number: String, val name: String? = null) : CallStatus()
}

