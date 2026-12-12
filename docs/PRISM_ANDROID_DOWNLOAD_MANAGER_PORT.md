# Prism-inspired Android Download Manager for ChatWork

## Product boundary

This is an Android-native implementation inside ChatWork, not a copy of Prism's Tauri desktop shell. It does not bundle the desktop app or require a companion app.

Upstream reference: https://github.com/FortoGraphy/prism-download-manager

## Implemented modules in this branch

- WorkManager + SQLite download queue, persistent history, categories, scheduled jobs, batch URL expansion, speed caps, resume checkpoints, notifications, SAF destinations, checksum verification and cleanup.
- HTTP/HTTPS segmented transfers (up to 32 connections) with server-aware single-stream fallback.
- FTP/FTPS binary transfers, passive mode, TLS, per-host encrypted credentials, guarded REST resume and proxy socket routing.
- Hugging Face search/file browsing and Android Keystore-encrypted access token.
- yt-dlp + FFmpeg in the optional embedded Debian ARM64 runtime for video, MP3, playlists, subtitles, chapter embedding, SponsorBlock and quality selection up to 8K/HDR.
- Finite HLS VOD native segment downloader with AES-128 identity keys, media byte ranges and checkpoints.
- Advanced HLS fallback through FFmpeg for discontinuities, same-origin alternate audio renditions and live streams. Root and child playlists are preflighted for SAMPLE-AES/non-identity keys; cross-origin child playlists fail closed. Live capture is bounded to two hours and can be cancelled from the queue.
- Static DASH native parser for a single muxed adaptation set/period; advanced multi-Period and separate audio/video adaptation-set manifests fall back to FFmpeg stream-copy muxing.
- HLS/DASH fallback maps all available audio streams and video streams into Matroska, preserving alternate audio tracks. It does not transcode.
- Magnet and direct .torrent downloads via aria2 in the existing Debian runtime, with max-peer control, file selection, extra trackers, no seeding, authenticated loopback JSON-RPC, piece bitfield and per-peer IDs, choking state, rates and bitfields.
- Persistent download history dashboard and opt-in local MCP/CLI bridge bound only to 127.0.0.1 with Android Keystore bearer-token storage.
- Proxy settings for HTTP and SOCKS5, with username/password encrypted by Android Keystore. Routing is integrated with HTTP(S) file transfers, yt-dlp video downloads and aria2 torrents. Plain FTP supports authenticated HTTP CONNECT tunnelling and unauthenticated SOCKS5; FTPS supports unauthenticated SOCKS5 only (HTTP proxy tunnelling is rejected).
- Android browser hand-off: exported ACTION_VIEW for HTTP/HTTPS/FTP/FTPS/magnet links plus ACTION_SEND text/plain. Incoming links populate the URL field for review; they never auto-start.

## Security and format boundaries

- DRM-protected content and HLS SAMPLE-AES/non-identity key formats remain unsupported. The advanced FFmpeg fallback is only used for parser-recognized non-DRM cases; it is not a DRM bypass.
- HLS live capture is limited to two hours per job. The user can cancel earlier.
- Advanced HLS/DASH FFmpeg fallback currently supports HTTP proxy routing only. yt-dlp and aria2 support HTTP/SOCKS5 proxy routing.
- FTP/FTPS proxy routing supports HTTP/SOCKS5 sockets without proxy authentication. Authenticated FTP proxy tunnelling is not implemented.
- Desktop Chrome/Edge/Firefox extension and native-messaging host cannot be embedded as-is in Android browsers. ChatWork supports Android Share/Open-with hand-off; background clipboard polling is intentionally not used.
- Torrent telemetry is aria2 JSON-RPC data (peer/seeder counts, peer rates and bitfields), not Prism's librqbit engine or a byte-for-byte clone of its detailed UI.
- FFmpeg stream-copy output is Matroska (.mkv) for compatibility. It does not re-encode unsupported codecs.
- Live HLS, multiple DASH periods and separate audio/video adaptation sets require the optional Debian runtime with FFmpeg installed.

## Verification gates

- Kotlin/JVM tests for protocol parsers, URL safety, range behavior, torrent telemetry and quality policy.
- Android CI must pass unit tests, manifest/permission checks and APK/AAB builds on the latest PR head.
- Live acceptance still required for FTP/FTPS proxy and REST/MDTM, HTTP/SOCKS5 proxy auth, HLS AES key servers, alternate audio/discontinuities/live capture, DASH multi-Period muxing, aria2 RPC peer data, tracker connectivity, yt-dlp sites, SAF permissions, process death/relaunch and scheduled Doze/reboot behavior.
- Real Android 16 device acceptance is a separate release gate. CI cannot substitute for installing the generated APK on the target phone and testing interruption/resume, scheduled work, notifications, storage permissions and process restart.
- Review licenses and security provenance of optional FFmpeg, yt-dlp and aria2 binaries before public release.

## Status

The listed modules have code in the draft PR. They are not considered release-verified until the latest CI succeeds and the real-device acceptance matrix passes. This is an Android-native port with explicit platform and format limits, not full desktop Prism parity.
