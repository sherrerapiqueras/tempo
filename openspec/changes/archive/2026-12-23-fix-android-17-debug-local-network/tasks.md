## Tasks

- [x] Declare `android.permission.ACCESS_LOCAL_NETWORK` in `app/src/debug/AndroidManifest.xml`
- [x] Add `127.0.0.1` to `app/src/debug/res/xml/network_security_config.xml`
- [x] Implement `LocalNetworkHostChecker` (`src/debug/`) and unit tests (`LocalNetworkHostCheckerTest`)
- [x] Implement debug and release `LocalNetworkPermissionEffect` and invoke from `CloudAccountScreen`
- [x] Document Android 17 local dev options in `docs/agents/BACKEND.md`
- [x] Run `:app` verification gates and verify release manifest excludes `ACCESS_LOCAL_NETWORK`
- [x] Validate OpenSpec and archive change
- [x] Verify live `http://10.0.2.2:8080` E2E flow on `Pixel_10` (API 37) without `adb reverse`
