# JARVIS background microphone lifecycle — 2026-12-01

## Intended behavior

JARVIS starts microphone capture only after the user enables it from a visible ChatWork screen and grants RECORD_AUDIO. The microphone capture and wake-word detection run in the non-exported foreground service `WakeWordAssistantService`, not in an Activity. The service uses the Android microphone foreground-service type and an ongoing notification with a mode toggle (Wake-word / Continuous conversation). The separate explicit Deactivate action stops the service and releases the microphone.

Removing ChatWork from Recents is not a user Stop action. The manifest already declares `android:stopWithTask="false"`; the service also records `onTaskRemoved` diagnostics and keeps the explicit user activation state. Android sticky recreation is allowed only while the saved JARVIS activation consent remains enabled. Returning to ChatWork can recover a saved active session while the app is visible.

## Changes in this pass

- Synchronize the Assistant Tools ON/OFF toggle's SharedPreferences flag with `JarvisSettingsStore.active`, which the service checks when Android recreates a sticky service.
- Treat a non-null service start Intent as the explicit user start request and persist that consent before the worker starts.
- On an Android foreground-start failure, clear both activation stores and show an honest error state rather than leaving a stale ON toggle.
- On explicit Stop, clear the persisted activation flag and status, stop foreground mode, release the microphone/AudioRecord and CPU wake lock, and remove the ongoing notification.
- Fix the Setup page's Deactivate action to deliver the service Stop action instead of calling `stopService()` with an action that Android never delivers.
- Add a Battery settings shortcut and explain that the user should set ChatWork to Unrestricted battery use and enable OEM Auto-launch where available.
- Notification remains ongoing and exposes a Wake-word / Continuous conversation mode toggle; changing modes never releases the microphone. The notification content opens ChatWork so the user can inspect the active assistant.
- Reconcile the app-level `JarvisSettingsStore.active` and service-level `KEY_ACTIVE` flags when Android recreates the sticky service with a null Intent, when the task is removed, and when Android destroys the service without an explicit user Stop. A Recents swipe must not clear either opt-in flag.

## Android platform and privacy limits

- This is an opt-in, visibly-notified microphone foreground service. It is not a hidden or silent microphone.
- Android 14+ restricts starting microphone foreground services from the background. The user must turn JARVIS ON while ChatWork is visible and microphone permission is granted.
- Android/OEM force-stop, battery management, thermal shutdown, permission revocation, or explicit Stop can terminate listening. No app can promise microphone continuity after a force-stop or bypass OS privacy controls.
- On Realme/ColorOS, the user may need to allow Unrestricted battery usage and Auto-launch / background activity in system settings. The app can open its App Info page but cannot silently grant these manufacturer controls.

## Verification

- Source changes committed to the existing open draft PR; no merge or release.
- Android Gradle/JVM workflow and physical-device verification are pending.
- Required device test: enable JARVIS from a visible ChatWork screen, wait for notification state LISTENING, swipe ChatWork from Recents, wait with screen locked, speak the configured wake phrase, verify microphone/wake response, reopen ChatWork and confirm ON state. Verify the notification mode toggle switches between wake-word and continuous conversation without releasing the mic. Use Deactivate JARVIS to stop the service and confirm the notification disappears and microphone is released.
- Repeat after setting Realme battery use to Unrestricted and enabling Auto-launch. Also verify ordinary Stop and Android force-stop behave as expected.

## Wake-word-only acknowledgement

When the configured wake phrase is detected in Wake-word mode but no command follows within the command-capture window, JARVIS must speak a short acknowledgement in the configured primary language (for example, “Yes, I'm listening. How can I help?”). This is a valid wake-word interaction, not a recognition failure. After speaking, it must return to wake-word listening without deactivating the foreground microphone service. If a command is recognized after the wake phrase, process the command normally. Continuous-conversation mode and barge-in handling must remain unchanged.
