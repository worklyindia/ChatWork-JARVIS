# Messages app upstream setup

ChatWork vendors the open-source Android SMS/MMS application from
[an1ndra/Messages](https://github.com/an1ndra/Messages) as a pinned Git submodule:

- Local path: `android-ai-voice/messages-app`
- Upstream branch: `Develop`
- Pinned upstream commit: `2f218a1466594c16ffb7d9474b6604f26c7979e8`
- Upstream app version at the pinned commit: `1.0.36`
- Upstream license: GNU GPL-3.0 (the upstream `LICENSE` file remains in the submodule)

## Checkout

For a fresh clone:

```bash
git clone --recurse-submodules https://github.com/worklyindia/ChatWork-JARVIS.git
```

For an existing checkout:

```bash
git submodule update --init --depth 1 android-ai-voice/messages-app
```

Do not use recursive submodule initialization for this path unless you also intend
to fetch the upstream repository's optional `scripts` submodule.

## Build the Messages APK independently

This is currently a separate Android application, not yet merged into the ChatWork
application ID or ChatWork launcher/navigation. Keeping it separate avoids
collisions between the two apps' manifests, SMS role handling, application IDs,
resources, and dependency graphs while the upstream app is validated.

The upstream revision specifies JDK 21, Gradle Wrapper 9.9.3, min SDK 29 and
target SDK 36. Its Gradle files currently request compile SDK 37.2. The hosted
GitHub runner does not currently offer that SDK platform, so the repository's
standalone CI workflow applies a build-only compatibility edit to compile against
stable Android SDK 36. The pinned upstream source itself is not modified by that
CI step. A local build can use the SDK requested by upstream, or apply the same
compile SDK edit when only SDK 36 is installed.

```bash
cd android-ai-voice/messages-app
./gradlew assembleDebug testDebugUnitTest
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

Install the APK, then select Messages as the Android default SMS app when prompted.
Grant SMS/MMS, contacts, notifications, phone-state (for multi-SIM), and media/photo
permissions as needed by the Android version and the feature being used.

The GitHub Actions workflow `.github/workflows/messages-app-build.yml` builds and
uploads the standalone debug APK as `ChatWork-Messages-upstream-debug` after the
unit tests and APK build succeed.

## Integration boundary

The upstream app provides its own launcher activity, package
`com.anindra.messages`, SMS/MMS receivers, provider/database layer, and UI.
This submodule setup preserves the complete upstream source and its independent
build. It does **not** embed the Messages screens inside ChatWork or change
ChatWork's existing Phone page. The app is installed/launched separately and must
be selected as the Android default SMS handler for full SMS/MMS operation.

## License and attribution

The upstream source is GPL-3.0. Keep its license and copyright notices intact.
Any distributed derivative work that incorporates or modifies this GPL-licensed
code must comply with GPL-3.0, including applicable source-code and notice
requirements. Review the license before distributing a combined ChatWork build.
