package com.worklyindia.aivoice.openuiphone.ui.components

import com.worklyindia.aivoice.openuiphone.model.ContactItem

/**
 * Full screen contact card shown above the tabs. Hosted by DialerScreen so that
 * the bottom navigation disappears and open/close transitions stay smooth.
 */
sealed interface ContactCardTarget {
  data class View(val contact: ContactItem) : ContactCardTarget
  data class Edit(val contact: ContactItem?, val initialNumber: String? = null) : ContactCardTarget
  data class Unknown(val number: String, val callLogId: Long? = null) : ContactCardTarget
}
