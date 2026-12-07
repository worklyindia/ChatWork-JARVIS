package com.worklyindia.aivoice.openuiphone.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.worklyindia.aivoice.R

@Immutable
data class DialpadButtonData(
  val digit: String,
  val latinT9: String = "",
  val symbol: String = "",
  val isVoicemail: Boolean = false
) {
  companion object {
    val defaultGrid: List<DialpadButtonData> = listOf(
      DialpadButtonData(digit = "1", isVoicemail = true),
      DialpadButtonData(digit = "2", latinT9 = "ABC"),
      DialpadButtonData(digit = "3", latinT9 = "DEF"),
      DialpadButtonData(digit = "4", latinT9 = "GHI"),
      DialpadButtonData(digit = "5", latinT9 = "JKL"),
      DialpadButtonData(digit = "6", latinT9 = "MNO"),
      DialpadButtonData(digit = "7", latinT9 = "PQRS"),
      DialpadButtonData(digit = "8", latinT9 = "TUV"),
      DialpadButtonData(digit = "9", latinT9 = "WXYZ"),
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
  val dateGroup: String = "Yesterday",
  val count: Int = 1,
  val callTypeDetails: String = "Incoming call, 0 min 40 sec",
  val phoneType: String = "Mobile phone",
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

