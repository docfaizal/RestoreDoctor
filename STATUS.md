# RestoreDoctor Status

## Initial release (December 26, 2026)

- Created standalone public repository `docfaizal/RestoreDoctor` from the optimized `Agent-Dev-Template`.
- Implemented Kotlin + Compose Material 3 app (`minSdk = 33`, `targetSdk = 36`, `io.github.docfaizal.restoredoctor`) with `topjohnwu/libsu:6.0.0` (KernelSU / KernelSU-Next / SukiSU / Magisk / APatch) and graceful non-root fallback.
- Implemented all 5 core post-restore engines + Root Power Tools + persistent `UndoLog` + 11 unit tests (`TimestampParserTest`, `StorageScopeTest`, `CleanupRulesTest`).
- Configured personal developer PKCS12 signing in GitHub Environment `android-release-signing` (private key stored strictly outside git at `%USERPROFILE%\.android-keys\docfaizal-release.p12`, public cert SHA-256 `6c7376a5344db7b59055e08cbd82aaf31758d9f689d530b181ce6371d5950634`).

## Hosted verification

- Debug build (`51930874152`, commit `2f1500e`): passed build, all 11 unit tests, and Android lint in **1m20s**.
- Signed R8 release build (`51931109678`, commit `f6cb0b5`):
  - `Android build` (R8 + unit tests + lint): **2m23s** — success.
  - `Sign and verify release APK` (16 KB `zipalign` + `apksigner` verify): **8s** — success.
  - Artifact: `RestoreDoctor-release-signed.apk` (**2,313,178 bytes**), SHA-256 `15ee6f62524865d1199111cb2b7881917c8e03902e76530d7e850c86c22b76ab` (verified locally against hosted `SHA256SUMS.txt`).
  - Zero Maven Central HTTP 429 errors across all builds.
- Complete debug+release `android/gradle.lockfile` (118 lines) committed and `LockMode.STRICT` re-enabled.

## Next

- Test `RestoreDoctor-release-signed.apk` on device with synthetic test folders first (before unlocking bootloader in non-root mode, then again after KernelSU root is active).
- Gather any real-device HyperOS/ROM quirks and extend the Root Tools tab or build the next standalone app from `Agent-Dev-Template`.
