# RestoreDoctor Status

## Initial release (December 26, 2026)

- Created standalone public repository `docfaizal/RestoreDoctor` using the optimized `Agent-Dev-Template`.
- Implemented Kotlin + Compose Material 3 app (`minSdk = 33`, `targetSdk = 36`, `io.github.docfaizal.restoredoctor`) with `topjohnwu/libsu:6.0.0` (KernelSU / Magisk / APatch) and graceful non-root fallback.
- Implemented all 5 core post-restore engines + Root Power Tools + persistent `UndoLog` + unit tests (`TimestampParserTest`, `StorageScopeTest`, `CleanupRulesTest`).
- Configured personal developer PKCS12 signing in GitHub Environment `android-release-signing` (key stored strictly outside git).

## Verification

- Pending initial GitHub Actions build, lockfile generation, and signed release APK verification.
