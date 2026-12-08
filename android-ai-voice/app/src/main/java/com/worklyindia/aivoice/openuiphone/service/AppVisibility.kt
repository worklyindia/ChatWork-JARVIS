package com.worklyindia.aivoice.openuiphone.service

/** Tracks whether our own UI is currently visible to the user. */
object AppVisibility {
  @Volatile
  var isForeground: Boolean = false
}
