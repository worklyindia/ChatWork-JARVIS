package com.worklyindia.aivoice

/** Holds only the live service instance; never retains an Activity. */
object MobileControlServiceRegistry { @Volatile var service: ChatWorkMobileControlService? = null }