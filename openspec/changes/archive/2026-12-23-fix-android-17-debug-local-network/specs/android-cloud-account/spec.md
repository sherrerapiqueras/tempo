## ADDED Requirements

### Requirement: Debug-only local network permission on Android 17+
Debug builds targeting API 37+ SHALL declare `android.permission.ACCESS_LOCAL_NETWORK` strictly in the `debug` source set and request it once when entering `CloudAccountScreen` if `TEMPO_API_BASE_URL` targets a local-network address. Release builds SHALL omit the permission and use a no-op effect.

#### Scenario: Debug build on API 37+ requests local network access for 10.0.2.2
- **WHEN** a debug build configured with `http://10.0.2.2:8080` opens Cloud Account settings on API 37+ without `ACCESS_LOCAL_NETWORK` granted
- **THEN** the app requests `android.permission.ACCESS_LOCAL_NETWORK` once so traffic to the emulator host backend succeeds

#### Scenario: Release build omits ACCESS_LOCAL_NETWORK
- **WHEN** the release manifest is merged
- **THEN** `android.permission.ACCESS_LOCAL_NETWORK` is absent from the merged release manifest
