# Proposal: Allow Local Network Access for Debug Backend on Android 17

## Problem

Tempo targets Android 17 (`targetSdk = 37`), which enforces the new
`android.permission.ACCESS_LOCAL_NETWORK` runtime permission for all outgoing TCP connections to
local network addresses — including the Android Emulator host alias `10.0.2.2` (RFC 1918
`10.0.0.0/8`), which is the default debug `TEMPO_API_BASE_URL` (`http://10.0.2.2:8080`).

Without declaring and requesting `ACCESS_LOCAL_NETWORK` in debug builds, tapping **Start syncing**
on an Android 17 emulator against a local backend times out silently after ~15s (`ETIMEDOUT`,
`err=110`).

## Solution

- Declare `android.permission.ACCESS_LOCAL_NETWORK` strictly in `app/src/debug/AndroidManifest.xml`
  (never in `main` or `release`).
- Allow `127.0.0.1` alongside `10.0.2.2` and `localhost` in
  `app/src/debug/res/xml/network_security_config.xml` (keeping `cleartextTrafficPermitted="false"`
  as the base config).
- Add a debug-only `LocalNetworkPermissionEffect` (no-op in `src/release/`) backed by a pure
  Kotlin `LocalNetworkHostChecker` that requests `ACCESS_LOCAL_NETWORK` once when opening
  `CloudAccountScreen` on API 37+ and only when `BuildConfig.TEMPO_API_BASE_URL` targets a LAN /
  link-local / `.local` address (skipping loopback and public hosts).
- Document both local dev workflows (`http://10.0.2.2:8080` and `http://localhost:8080` +
  `adb reverse`) in `docs/agents/BACKEND.md`.

## Non-goals

- Do not add `ACCESS_LOCAL_NETWORK` to release builds or `src/main/AndroidManifest.xml`.
- Do not change production `TEMPO_API_BASE_URL` enforcement (HTTPS-only, empty default).
- Do not alter `CloudAccountContent` UI or cloud API client behavior.
