# Prism-inspired Android Download Manager for ChatWork

## Product boundary

This is an Android-native port of selected Prism capabilities into the existing ChatWork app. Do not embed or launch the Prism Tauri desktop application, and do not add a companion app. Prism's React/Tauri desktop shell and browser native-messaging host are not Android components.

Upstream reference: https://github.com/FortoGraphy/prism-download-manager
Upstream release reviewed: v1.3.2 (2026-12-07), commit 404a0ddc571f4bd3b7b6f37d67fb7c4afdf0c8ab.

## ChatWork integration requirements

Expose the manager from the existing AI Model Downloads area and retain ChatWork's current navigation and theme. Core HTTP/HTTPS, FTP/FTPS, HLS and DASH downloads remain independent of the JARVIS coding environment. Optional yt-dlp/FFmpeg video and aria2 magnet features use ChatWork's existing embedded Debian runtime; they do not require a separate app.

### Required Android-native capabilities

1. HTTP/HTTPS download queue with persistent SQLite metadata.
2. Segmented HTTP downloads when the server advertises byte ranges; automatically fall back to a single stream when it does not.
3. Pause, resume, cancel, retry, bounded concurrency, per-download speed limits, and an explicit Wi-Fi-only/mobile-data policy.
4. Crash-safe checkpoints and resume validation using URL, expected length, ETag and Last-Modified.
5. Progress, current speed, ETA, downloaded/total bytes, state, and destination.
6. SHA-256 verification when a trusted digest is supplied; never invent a digest.
7. Hugging Face model URL/repository download flow, with optional user-provided access token stored using Android Keystore-backed encryption. Never log or expose tokens.
8. Download notifications and Android foreground-service behavior for long transfers; obey Android background execution limits.
9. Storage destination selection through Storage Access Framework, with app-private storage as a safe default.
10. Dark/light ChatWork styling, accessible controls, and recovery after process death.

### Additional Prism-inspired modules

- Video extraction: yt-dlp plus FFmpeg inside ChatWork's embedded Debian ARM64 runtime; provide quality selection, MP3 extraction, subtitle embedding, and playlist-to-ZIP export. Exact codec/format selection, cookies and site-specific compatibility remain follow-up work.
- HLS/DASH: playlist parsing and segment download with strict size/count limits and host-scoped credentials.
- BitTorrent/magnet: aria2 runs inside ChatWork's existing embedded Debian runtime; results are packaged as ZIP archives for Android storage. This is not a native Rust/libtorrent port.
- Browser capture: Android share-intent and explicit clipboard import, plus opt-in foreground-only clipboard change monitoring while the manager screen is open. Do not claim desktop Chrome/Firefox native-messaging parity; Android browsers do not expose the same desktop host integration.

## Architecture constraints

- Keep all user-visible download management inside ChatWork.
- Do not package Tauri, React desktop UI, desktop browser extension, or desktop executables in the Android APK.
- Prefer a tested Android-native Kotlin service/repository and SQLite persistence first. If the Rust Prism engine is reused, it must be built for Android ARM64 through an explicit NDK/Cargo target pipeline and exposed through a narrow JNI interface; desktop-only crates must stay out of the Android dependency graph.
- Keep the existing Debian ARM64 CODING environment independent. Do not replace or delete it.
- Do not silently use cellular data for large downloads. Show size and network policy before starting; honor the user's choice.
- Never claim a download is complete until file length and any supplied checksum are verified.

## Acceptance gates

- Unit tests for range negotiation, segment boundaries, retries, resume validators, checksum mismatch, and path safety.
- Add tests for shared bandwidth throttling, Wi-Fi policy persistence, and SAF destination permission recovery.
- Instrumentation tests for pause/resume, process death/relaunch, notification actions, and SAF destinations.
- CI builds the ARM64 APK and runs all relevant tests.
- Manual test on a real Android 16 device: multi-connection server, single-connection server, interrupted network, app swipe/relaunch, large model file, and checksum failure.
- Separate license audit for Prism crates and every video/torrent dependency before release.

## Delivery status (2026-12-10)

Implemented in the current draft PR:
- ChatWork Download Models > CODING entry and in-app download queue.
- WorkManager-backed HTTP/HTTPS and FTP/FTPS downloads with foreground notifications.
- FTP/FTPS binary transfers, passive mode, explicit/implicit TLS, encrypted per-host credentials, and REST resume guarded by remote size and modification time.
- Finite clear HLS VOD playlists: highest-bandwidth variant selection, MPEG-TS/fMP4 segment concatenation, bounded playlist/segment sizes, and per-segment crash-safe resume checkpoints.
- Static DASH MPD downloads for a single muxed audio/video adaptation set using SegmentList or duration-based SegmentTemplate, with per-segment resume checkpoints.
- Server byte-range probe, up to 32 parallel segments, and single-connection fallback.
- Pause/cancel and resume with segment checkpoints; ETag/Last-Modified and known file-length validation before reusing partial data.
- Optional SHA-256 verification.
- Live progress, speed and ETA in the queue and updated foreground notification.
- Optional per-download bandwidth cap shared across parallel segments (0 means unlimited).
- Persistent user-selected download folder through Android Storage Access Framework; Android Downloads/ChatWork remains the default.
- Download queue metadata persisted in SQLite; WorkManager persists work state; batch URL import supports up to 50 links, with duplicate filtering and Pause All/Resume All controls.
- Persistent user-defined categories, per-item category display, Move to Category action and queue category filter.
- Delayed scheduled downloads (0–525600 minutes), including calendar date/time selection and scheduled batch imports, using WorkManager initial delays; schedule metadata is persisted in SQLite and network constraints remain enforced.
- Explicit Paste link from clipboard action plus opt-in clipboard monitoring while the Download Manager Activity is foregrounded; supported links populate the URL field for review and never auto-start a download. Android 10+ background clipboard restrictions are respected.
- Optional HTTP or SOCKS5 proxy host/port applied to HTTP/HTTPS file-worker requests only; proxy type and endpoint persist across app restarts and retries. Authentication and FTP/video/torrent routing are not implemented.
- Hugging Face model search, public repository file browsing and optional Android Keystore AES-GCM read-token storage; token forwarding is restricted to huggingface.co and stripped on CDN redirects. Gated/private repository acceptance remains pending.
- Completed content downloads expose Open and Share actions through Android content URIs.
- Completed items check whether the saved file still exists; missing files are clearly marked and can be downloaded again without overwriting the original queue record.
- Video/audio extraction via yt-dlp and FFmpeg inside the optional Debian runtime, with selectable maximum video quality (Best/2160p/1440p/1080p/720p/480p/360p), MP3 conversion, subtitle language filters, optional subtitle embedding, and playlist ZIP export that includes downloaded media plus requested subtitle sidecars.
- Magnet links and direct HTTP(S) .torrent files via aria2 inside the optional Debian runtime; completed multi-file torrents are exported as ZIP archives, with a configurable 1–32 peer cap.
- Opt-in daily 30-day retention worker (off by default); records completion time in a dedicated SQLite table independent of WorkManager history, deletes the exact saved MediaStore/SAF content URI after 30 days when Android's provider confirms deletion, then removes the queue row; unsupported file-path destinations are retained. Per-item Keep in list prevents automatic removal.

Not yet implemented:
- DASH SegmentTimeline, multiple Periods/adaptation sets, external audio/video muxing, subtitles, and advanced template tokens.
- FTP server-specific REST/MDTM compatibility still needs live-server acceptance tests.
- HLS encryption (AES-128), byte-range segments, live playlists, external audio renditions, and manual quality selection.
- Native Android libtorrent parity, per-file selection/export, and detailed peer/piece/tracker UI; magnet and direct .torrent downloads use an aria2 adapter with a configurable max-peer cap and ZIP export.
- Gated/private Hugging Face repository acceptance still requires a live authenticated model test.
- Desktop browser extension/native messaging parity (Android share handoff and opt-in foreground clipboard monitoring are implemented; background clipboard monitoring remains intentionally disabled).
- Authenticated proxy credentials and proxy routing for FTP/video/torrent workers.
- Exact-format/codec selection, authenticated-site cookies, and real-site yt-dlp acceptance tests. Playlist ZIP export is implemented; sidecars are included in the archive when subtitle download is enabled.
- Torrent/video engine installation and download, FTP/FTPS REST/MDTM behavior, authenticated Hugging Face downloads, and SAF folder behavior still need live acceptance tests.
- Full acceptance tests and real-device validation.
- Scheduled-download reboot/Doze acceptance, HTTP/SOCKS5 proxy routing and category migration tests. JVM coverage verifies completion-time expiry and Keep in list behavior.

This is a functional first Android downloader slice, not full Prism feature parity. Keep the PR draft until CI passes and real Android device tests validate large files, interruption/relaunch, range servers, single-stream servers and checksum failures.
