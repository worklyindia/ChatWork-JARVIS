package com.worklyindia.aivoice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisDistributionPolicyTest {
    @Test fun directBuildCanOfferUserEnabledAccessibilityControl() {
        assertTrue(JarvisDistributionPolicy.allowsAccessibilityAutomation("direct"))
    }

    @Test fun playStoreBuildDisablesAccessibilityAutomation() {
        assertFalse(JarvisDistributionPolicy.allowsAccessibilityAutomation("playStore"))
        assertFalse(JarvisDistributionPolicy.allowsAccessibilityAutomation("PLAYSTORE"))
    }
}
