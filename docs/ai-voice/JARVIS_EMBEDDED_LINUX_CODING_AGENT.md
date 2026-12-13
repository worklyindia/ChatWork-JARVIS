# JARVIS embedded Linux coding agent

## Product boundary

The Linux runtime, terminal, package manager and coding agent run inside the existing ChatWork APK and its app-private storage. No Termux installation, companion APK, root access or user-visible external Linux app is required.

## Current implementation

- PRoot Kotlin launcher/PTY bridge is pinned to upstream oonid/pr commit `4ee28730225dddce0d942f84fbc2ad9431a68241`.
- ChatWork's Gradle build downloads the three ARM64 native runtime binaries from that immutable commit and verifies each Git blob SHA-1 before packaging.
- The PTY JNI bridge is compiled from the pinned upstream C source using ChatWork's existing NDK/CMake toolchain.
- The CODING category in Download Models opens the in-app Linux Environment screen.
- The embedded PRoot CLI installs Debian ARM64 under ChatWork's private files directory. The Linux root filesystem is downloaded after install and is not bundled in the APK.
- The screen provides measured Debian rootfs storage, cancellation, an interactive terminal and a reviewed development package installer.
- Debian installation, package installation and AI coding tasks use ChatWork's existing `JarvisTaskForegroundService` plus the local task journal. Its ongoing notification has a Stop action; stopping the journal cancels the active Linux process. The interactive terminal is still tied to the Linux screen and is not yet a persistent background terminal.
- The app-private workspace is `/root/chatwork-workspace` inside Debian. The runner supports bounded writes/appends, safe readback and direct argv execution.
- `JarvisLinuxCodingAgent` connects the configured JARVIS API provider to the existing bounded `JarvisAgentLoop`. Its registered skills are `linux.write_file`, `linux.review_file` and `linux.exec`.
- The agent uses a maximum of 18 actions and a 15-minute deadline, workspace-state-aware idempotency keys, bounded file/output sizes, complete changed-file review, successful command execution, and build/test evidence gates. Non-zero command exits and captured error output are returned to the planner so it can revise files and retry after workspace state changes.
- Package installs are restricted to the reviewed apt catalog. Network, package, shell, destructive and publishing commands require explicit user approval. Active Linux processes observe the agent cancellation signal.

## Compatibility and size

- ChatWork's app-wide minSdk remains API 26.
- The embedded PRoot runtime is gated to Android API 28+; Android 8.0/8.1 devices keep ChatWork but cannot start this Linux runtime.
- Only ARM64 native binaries are packaged, matching ChatWork's current ABI configuration.
- The three upstream native runtime files total 4,490,160 bytes before APK compression; the Linux rootfs is a separate download and does not inflate the initial APK by its full size.
- The exact rootfs size is measured from the installed files on-device. No fixed download-size claim is made.
- Android APK builds may still require remote CI because a complete Android SDK/NDK toolchain is not bundled for ARM64 Linux. Python, Node.js, Java, Git and native Linux development tools are the initial local target.

## Coding safety contract

`JarvisCodingAgentPolicy` and the Linux runner enforce:
- relative workspace paths only, traversal rejection, symlink checks and app-private file operations;
- bounded command argv and output; no implicit shell interpolation;
- an allowlisted apt package catalog;
- confirmation for network, package installation, shell, destructive, ADB and publishing operations;
- deterministic duplicate-action blocking;
- readback verification for writes and complete review of each changed workspace file;
- completion gates that require task-relevant build/test commands to exit successfully.

The agent must never report a build, test, APK or command as successful without corresponding runner evidence. Code chunks and terminal output used for planning are sent to the configured JARVIS AI provider; users should not include passwords or private keys.

## Upstream licensing

Upstream license map:
https://github.com/oonid/pr/blob/4ee28730225dddce0d942f84fbc2ad9431a68241/LICENSE

- Android Kotlin bridge: MIT.
- `libproot.so`: GPL-2.0-or-later; combined binary GPL-3.0-or-later because it links talloc (LGPL-3.0-or-later).
- `libproot-loader.so`: GPL-2.0-or-later.
- `libpr-cli.so`: GPL-3.0-or-later.

Any distributed APK must preserve applicable upstream notices and provide corresponding source/build materials as required by GPL/LGPL terms. Do not redistribute modified native binaries without rebuilding from the pinned source and reviewing corresponding-source obligations.

## Remaining release gates

- Latest GitHub Actions checks and APK build must pass.
- Install Debian, install development packages, run terminal commands, execute a real API-planned coding task, verify cancellation/process cleanup and relaunch on an ARM64 Android 16 device.
- Verify the existing foreground-service notification and Stop action on Android 16. Interactive terminal sessions still need their own persistent background-session lifecycle if they must survive leaving the Linux screen.
- The end-to-end device test must confirm the upstream PRoot CLI's rootfs path, DNS behavior, native loader resolution and actual disk usage on the target phone.
- Do not call this release-ready or merge the draft PR until CI, license review and device verification pass.
