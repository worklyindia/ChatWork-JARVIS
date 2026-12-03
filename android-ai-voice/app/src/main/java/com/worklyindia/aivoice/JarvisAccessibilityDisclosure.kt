package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Context

/** Separate, affirmative disclosure for the sensitive Accessibility screen/control capability. */
object JarvisAccessibilityDisclosure {
    private const val PREFS = "chatwork_privacy_controls"
    private const val KEY_ACCEPTED = "accessibility_disclosure_accepted_v1"

    fun isAccepted(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACCEPTED, false)

    fun show(activity: Activity, onAccepted: () -> Unit) {
        if (isAccepted(activity)) {
            onAccepted()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("JARVIS screen access and device control")
            .setMessage(
                "If you enable Android Accessibility for ChatWork, JARVIS can read visible text and control labels in the foreground app, and can tap, type and scroll when you explicitly ask it to perform a phone task. For a screen-inspection request, Android may provide a screenshot; OCR and visual labels are processed on this phone. Screen text and screenshots are not stored as a screen recording and are not sent to cloud AI by the screen-analysis path.\n\n" +
                "This access can expose private information shown by other apps. JARVIS skips screenshot OCR when it detects password or Android-sensitive fields, but no automated detector is perfect. Do not ask it to inspect a screen containing OTPs, passwords, banking details or private content you do not want processed.\n\n" +
                "Android still controls secure screens, permission dialogs, protected content and actions requiring system confirmation. You can turn this service off any time in Android Accessibility settings. Read the ChatWork Privacy Policy for other cloud AI, microphone, camera, notification and relay data flows."
            )
            .setNegativeButton("Not now", null)
            .setPositiveButton("I understand and continue") { _, _ ->
                val saved = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_ACCEPTED, true).commit()
                if (saved) onAccepted()
            }
            .show()
    }
}
