# RestoreDoctor — Agent Instructions

Built on the cloud-first `Agent-Dev-Template`. Follow zero-local-bloat rules:

- Never install JDK, Gradle, Android SDK/NDK, Android Studio, Node/npm, or emulators locally.
- Run all builds, unit tests, lint, R8 releases, signing, and Repomix bundles on GitHub Actions.
- Keep root code strictly safe: never remount `/system`, `/vendor`, or `/product` read-write, never drop page cache (`echo 3 > /proc/sys/vm/drop_caches`), and never silently delete user media.
- All modifying operations must preview first and record an `UndoEntry` in `UndoLog`.
- Root backend is `topjohnwu/libsu` (`6.0.0`) — compatible with KernelSU, KernelSU-Next, SukiSU, Magisk, and APatch, with graceful non-root fallback.
- Release signing uses the `android-release-signing` GitHub Environment (`ANDROID_RELEASE_KEYSTORE`, `ANDROID_RELEASE_PASSWORD`, `ANDROID_RELEASE_CERT_SHA256`).
