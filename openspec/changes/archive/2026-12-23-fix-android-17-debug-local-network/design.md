# Design: Debug-Only Android 17 Local Network Permission

## Isolation Guarantee

- `app/src/debug/AndroidManifest.xml` is merged only into `debug` builds; release builds MUST NOT
  declare `android.permission.ACCESS_LOCAL_NETWORK`.
- `LocalNetworkPermissionEffect` uses Gradle source-set specialization:
  - `src/debug/java/.../LocalNetworkPermissionEffect.kt` requests `ACCESS_LOCAL_NETWORK` only on
    `SDK_INT >= 37` when `LocalNetworkHostChecker.isLocalNetworkUrl(BuildConfig.TEMPO_API_BASE_URL)`
    is `true`.
  - `src/release/java/.../LocalNetworkPermissionEffect.kt` is an empty `@Composable` no-op.
- `LocalNetworkHostChecker` lives under `src/debug/` so zero debug-only host-classification logic
  ships in release artifacts, while `testDebugUnitTest` exercises every branch directly.

## Host Classification Rules (`LocalNetworkHostChecker`)

Returns `true` only for:
- IPv4 RFC 1918: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`
- IPv4 link-local: `169.254.0.0/16`
- IPv6 ULA (`fc00::/7`) and link-local (`fe80::/10`), stripping brackets and zone IDs
- mDNS hostnames ending in `.local`

Returns `false` for loopback (`localhost`, `127.0.0.1`, `::1`), public hosts/IPs, blank strings,
and malformed URIs.

## UX & Re-prompt Invariant

`LaunchedEffect(Unit)` checks `ContextCompat.checkSelfPermission` once when entering
`CloudAccountScreen` and launches the system permission prompt only if not yet granted. It does
not loop if denied.
