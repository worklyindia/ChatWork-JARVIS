# JARVIS Native UI Audit — 2026-12-01

## Scope reviewed and updated

- Assistant Tools: English labels and helper descriptions for all visible primary actions; added missing explanations for Control Center, RAM/thermal profiling, semantic search, AI memory-sharing consent, semantic-model downloads, MCP, Smart Home, and background task controls.
- Mobile Control: English control labels and help descriptions; normalized button wrapping, touch target size, and small-screen page scrolling.
- Download Model: Wi-Fi and explicitly confirmed metered-network actions, progress/status content, and consistent button sizing.
- Speech Downloads: model and speech-pack controls now use the shared wrapping/touch-target style. Hindi/Gujarati voice-test sample sentences and language names remain localized intentionally because they are test content and language choices, not untranslated UI.
- Control Center: theme-aware cards, readable detail text, and full-page scrolling.
- MCP and Home Assistant settings: consistent field sizing, full-width wrapping buttons, and full-page scrolling.
- Notifications: theme-aware notification cards and full-page scrolling.
- Agent Team Manager: removed the fixed light-only card background, applied the active theme floating surface, and normalized action-button wrapping.
- AI Agent task screen: replaced Hinglish status/error copy with English, changed the horizontal row of five controls into a vertical full-width action list, and made the entire screen scroll as one page.
- Permission setup and JARVIS setup: theme-aware surfaces, readable helper copy, and consistent action-button sizing.

## Shared UI rules

JarvisUiStyle centralizes density-independent spacing, full-width buttons, 48 dp minimum touch targets, multiline labels (up to three lines), body text spacing, theme-aware card surfaces, and fill-viewport scrolling. Text colors are inherited from the active Android DayNight theme unless a screen already uses its own explicit light/dark palette.

## Verification status

- Source-level English audit: completed for the reviewed Assistant Tools and Mobile Control flows. Remaining non-English strings in the reviewed flow are intentional language names or Hindi/Gujarati speech-test samples.
- Source-level dark/light review: fixed the identified light-only Agent Team card surface and normalized theme-aware card backgrounds in Control Center, Notifications, and Permission Setup.
- Small-screen layout: added full-page scrolling where controls could otherwise be pushed off-screen; long button labels now wrap.
- Android Gradle/JVM workflow: pending for the latest UI commit; do not treat earlier cancelled runs as failures or passes.
- Physical verification: still required on a small Android screen and on Android 16 (including both system light and dark modes). No device screenshot, touch, or accessibility verification is claimed here.
- PR remains open and unmerged. No APK release or deployment was performed.
