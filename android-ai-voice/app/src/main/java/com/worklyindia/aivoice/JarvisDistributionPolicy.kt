package com.worklyindia.aivoice

/** Distribution-specific capabilities; the Play flavor must not ship autonomous Accessibility automation. */
object JarvisDistributionPolicy {
    fun allowsAccessibilityAutomation(flavor: String): Boolean =
        !flavor.equals("playStore", ignoreCase = true)
}
