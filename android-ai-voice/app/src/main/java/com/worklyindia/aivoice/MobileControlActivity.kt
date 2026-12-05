package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Compatibility route for older intents. The standalone manual Mobile Control
 * screen has been retired; Android access is managed from System Permissions.
 * JARVIS automation continues to use the existing Accessibility service.
 */
class MobileControlActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, JarvisPermissionSetupActivity::class.java))
        finish()
    }
}
