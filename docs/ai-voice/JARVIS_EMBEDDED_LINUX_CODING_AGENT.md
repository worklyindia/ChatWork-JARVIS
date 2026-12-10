# JARVIS embedded Linux coding agent — implementation contract

## Product boundary

The Linux runtime, terminal, package manager and coding agent belong inside the existing ChatWork APK and its app-private storage. No Termux installation, companion APK, root access, or user-visible external Linux app is part of the design.

## Runtime candidate

Use the standalone :proot-engine Android library from https://github.com/oonid/pr as the PRoot execution foundation. Pin an immutable upstream commit before integration; do not track a floating branch in a release build.

Upstream exposes ProotHost and ProotLauncher, with ARM64 pr-cli/PROOT loader runtime and Debian/Alpine distro support. Its Android library currently declares minSdk 28 and compileSdk 37, while ChatWork declares minSdk 26 and compileSdk 36. Resolve those compatibility differences and verify exact API/native behavior before adding it as an app dependency. Do not bypass Android W^X, SELinux, seccomp, or ABI restrictions.

## Required integration phases

1. Engine integration: pin/vendor the upstream library, reconcile Android SDK/minSdk requirements, validate ARM64 native libraries, and preserve upstream multi-license notices and GPL source obligations for distributed native binaries.
2. Private Linux installation: install a Debian ARM64 root filesystem under ChatWork's private files directory; use atomic partial downloads, checksums/digests, cancellation, retry/resume, free-space checks, and cleanup of incomplete installs. Do not bundle the root filesystem in the APK.
3. In-app terminal: expose an embedded terminal/session manager and a foreground service for long-running tasks. Sessions must be cancellable and controlled by an ongoing notification.
4. Package catalog: start with reviewed packages only (Python, Git, Node.js, Java/Gradle, Clang/CMake, SQLite and basic build tools). Package installs always require user approval and report actual disk usage.
5. Coding agent: reuse ChatWork's existing bounded JarvisAgentLoop and plan/execute/verify contract. The Linux runner is a capability adapter, not an unrestricted shell endpoint.
6. Verification: test unit policy, Gradle build, engine installation, package installation, terminal I/O, cancellation, process cleanup, offline relaunch, and an ARM64 Android 16 device before calling the feature ready.

## Coding safety contract

JarvisCodingAgentPolicy is the first implementation slice. It defines app-private relative workspace paths with traversal/absolute-path rejection; bounded argv and output sizes (no implicit shell interpolation); a reviewed initial apt package catalog; explicit confirmation for package installation, shell execution, network operations, destructive commands, Git publishing and ADB; and completion gates requiring changed-file review plus all task-required build/test checks to pass.

This policy is not itself a terminal or Linux runtime. The agent must not claim that code was run, built, tested, or an APK was produced unless the connected runner returns verifiable evidence.

## Distribution and licensing

The upstream oonid/pr project identifies Android library code as MIT and PRoot/pr-cli native components as GPL-2.0-or-later / GPL-3.0-or-later (including linked components with their own notices). Before shipping copied or linked binaries, preserve notices, provide corresponding source as required by applicable licenses, and review the final distribution arrangement. Do not silently download or bundle upstream binaries without this review.

## Pinned runtime integration

ChatWork now vendors the Kotlin PTY/PROot launcher bridge from upstream oonid/pr at immutable commit `4ee28730225dddce0d942f84fbc2ad9431a68241`. The Android build downloads the three ARM64 native runtime files from that exact commit and verifies their Git blob SHA-1 values before packaging. The JNI PTY bridge is compiled from the pinned upstream C source using ChatWork's NDK/CMake toolchain.

The runtime is gated to Android API 28+; ChatWork's app-wide minSdk remains 26. The Linux root filesystem is not bundled in the APK. The in-app setup screen invokes the pinned PRoot CLI to install Debian into ChatWork's private files directory, then offers an interactive terminal and a reviewed development-package installer. Actual rootfs size is measured on-device after installation.

Upstream license map: https://github.com/oonid/pr/blob/4ee28730225dddce0d942f84fbc2ad9431a68241/LICENSE
- Android Kotlin bridge: MIT.
- `libproot.so`: GPL-2.0-or-later; combined binary GPL-3.0-or-later because it links talloc (LGPL-3.0-or-later).
- `libproot-loader.so`: GPL-2.0-or-later.
- `libpr-cli.so`: GPL-3.0-or-later.

Any distributed APK must preserve the applicable upstream notices and provide corresponding source/build materials as required by GPL/LGPL terms. Do not alter or redistribute modified native binaries without rebuilding from the pinned source and reviewing the corresponding-source obligations.

## Remaining verification

The Linux runner and UI are now wired into the app source, but the feature must not be called release-ready until CI compiles the ARM64 JNI bridge and packages the pinned native binaries, and an Android API 28+ ARM64 device verifies install, terminal I/O, package installation, cancellation, process cleanup, and relaunch. The autonomous LLM planner/agent loop still needs a dedicated adapter to dispatch coding tasks through this runner.
