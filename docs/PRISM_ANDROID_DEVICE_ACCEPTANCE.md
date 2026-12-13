# Prism Android device acceptance checklist

Run this checklist on a physical Android 16 device after installing the signed ChatWork APK built from the latest PR #23 head. CI/JVM tests do not replace these checks.

## Core download and recovery
- [ ] HTTP server with byte-range support: start a multi-connection download; verify final size and SHA-256.
- [ ] HTTP server without byte ranges: verify automatic single-stream fallback.
- [ ] Pause, resume, lose network, restore network; verify no duplicated or missing bytes.
- [ ] Force-stop ChatWork during transfer, relaunch, resume; verify checkpoint recovery.
- [ ] Save to Android Downloads and to a user-selected SAF folder; revoke/regrant access and verify safe error handling.
- [ ] Confirm notification progress, pause/cancel actions and completion state.
- [ ] Schedule a download; test app closed, Doze, reboot and network constraints.

## Advanced media
- [ ] HLS VOD native path: clear playlist, AES-128 identity key and byte-range segment.
- [ ] HLS FFmpeg fallback: discontinuity playlist and alternate audio renditions; verify all expected audio tracks in the resulting MKV.
- [ ] HLS live stream: verify bounded two-hour capture and user cancellation.
- [ ] DASH native path: single-period muxed stream.
- [ ] DASH FFmpeg fallback: multiple Periods and separate audio/video adaptation sets; verify output audio/video tracks.
- [ ] Negative security tests: DRM ContentProtection and HLS SAMPLE-AES/non-identity keys must fail closed; no DRM bypass.
- [ ] Test missing FFmpeg/Debian runtime and verify actionable error messaging.

## Torrent and proxy
- [ ] Magnet and direct .torrent: verify aria2 RPC starts only on loopback and shuts down after completion/cancel.
- [ ] Verify piece-map grid changes during transfer and peer/seeder/rate diagnostics refresh.
- [ ] Test selected files, extra trackers, max peer cap, no seeding and ZIP export.
- [ ] HTTP proxy with credentials: test HTTP and HTTPS file downloads.
- [ ] SOCKS5 proxy with credentials: test yt-dlp and aria2.
- [ ] FTP/FTPS proxy: test HTTP and SOCKS5 proxy without proxy authentication; authenticated FTP proxy must report unsupported.
- [ ] Advanced FFmpeg stream fallback: test HTTP proxy; SOCKS5 must report unsupported.

## Browser and bridge
- [ ] From a browser, Open with ChatWork for HTTP/HTTPS/FTP/FTPS/magnet; confirm URL is filled for review only.
- [ ] Share a link to ChatWork; confirm it is not auto-started.
- [ ] Enable foreground clipboard monitoring; verify it only fills the URL field while Download Manager is visible.
- [ ] Start/stop JARVIS MCP bridge; verify loopback-only endpoint, token auth and CLI shim cleanup.

## Record results

Record device model, Android build, ChatWork version, network type, test URL/provider (never include access tokens), pass/fail, logs and any reproducible steps. Do not mark PR #23 release-ready until every applicable test passes and the signed APK/AAB artifacts are verified.
