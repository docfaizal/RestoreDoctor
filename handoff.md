# RestoreDoctor — Handoff

> **Status:** Early prototype (`0.1.0`). Cloud CI, strict Gradle locking, Repomix, and signed R8 release builds are all working, **but the user reports the Android app is not properly functional yet and the theme needs to be redone in Material 3 AMOLED Black.** Do not treat `0.1.0` as stable until real-device symptoms are reproduced, fixed, and verified one feature at a time.

## Repositories & Current State

| Repo | Branch / Latest Commit | Purpose |
| --- | --- | --- |
| [`docfaizal/RestoreDoctor`](https://github.com/docfaizal/RestoreDoctor) | `main` (`2b875a4` + this handoff) | Standalone Kotlin + Compose Material 3 post-restore & root doctor (`io.github.docfaizal.restoredoctor`, `minSdk = 33`, `targetSdk = 36`, `libsu:core:6.0.0`). |
| [`docfaizal/Agent-Dev-Template`](https://github.com/docfaizal/Agent-Dev-Template) | `main` (`9238b0d`) | Cloud-first template (Kotlin Android + opt-in Rust Windows x64, GCS Maven Central mirror, Repomix GH Action, reusable APK signing). |
| [`docfaizal/Fenrir-Storage`](https://github.com/docfaizal/Fenrir-Storage) | `rust-rebuild` (`f952ed6`) | Left paused/untouched. User plans to use `Alex4SSB/ADB-Explorer` for backups (possible future Rust rewrite). |

## Verified Builds & Artifacts

- **Template CI (`Agent-Dev-Template`):**
  - Cold Android (`51929682514`): **75 s** (down from 117 s — zero HTTP 429s)
  - Warm Android (`51929998738`): **48 s**
  - Repomix (`51929682419`): **passed** (`41,741 B`)
  - Windows (`51929682434`): **passed** (auto-skipped missing Rust crate)
- **RestoreDoctor CI (`RestoreDoctor`):**
  - Debug + 11 unit tests + Lint (`51930874152`, commit `2f1500e`): **1m20s** — passed
  - Signed R8 release (`51931109678`, commit `f6cb0b5`): build **2m23s**, sign+verify **8s** — passed
  - Strict-lock check (`51931533762`, commit `2b875a4`, `LockMode.STRICT`, 118-line debug+release `android/gradle.lockfile`): **2m47s** — passed
- **Local signed APK reference:**
  - `Artifacts/Android/RestoreDoctor/f6cb0b59abfb39286dd1998481aa7798ec5147ac/51931109678-1/RestoreDoctor-release-signed-f6cb0b59abfb39286dd1998481aa7798ec5147ac/RestoreDoctor-release-signed.apk`
  - Size: `2,313,178 bytes` · SHA-256: `15ee6f62524865d1199111cb2b7881917c8e03902e76530d7e850c86c22b76ab`
- **Personal developer release signing key (keep outside git):**
  - Local path: `C:\Users\Admin\.android-keys\docfaizal-release.p12` (RSA 4096-bit PKCS12; password in sibling `docfaizal-release.password.txt`, NTFS ACL restricted to current user). **Never commit, log, or print secrets.**
  - Public certificate SHA-256: `6c7376a5344db7b59055e08cbd82aaf31758d9f689d530b181ce6371d5950634`
  - GitHub Environment on `docfaizal/RestoreDoctor`: `android-release-signing` (`ANDROID_RELEASE_KEYSTORE`, `ANDROID_RELEASE_PASSWORD`, variable `ANDROID_RELEASE_CERT_SHA256`).

## Known Gaps & Immediate Next Priorities

### 1. Theme & UI Overhaul — Material 3 AMOLED Black (Required)
- The user disliked the current theme in [`DoctorTheme.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/ui/DoctorTheme.kt) (which uses dynamic/slate dark tones instead of pure black).
- **Required design:** True **Material 3 AMOLED Black**:
  - `background = #000000`, `surface = #000000`, `surfaceContainerLowest = #000000`
  - Subtle tonal dark cards (`#0A0A0A` / `#121212` / `#181818`) with crisp hairline borders (`#222222`–`#2A2A2A`) instead of heavy elevation shadows
  - Pure black system status bar & navigation bar (edge-to-edge light icons)
  - High-contrast accessible text (`#F5F5F5` primary, `#A3A3A3` secondary), sharp accent color (e.g. crisp cyan/teal or emerald), clean status chips for `OK` / `WARN` / `ROOT` / `ERROR`
  - Keep it calm, fast, and uncluttered — no stuttering animations or bloated widgets.

### 2. Functionality Is Not Working Properly — Debug Feature-by-Feature
- **Ask the user for the exact symptoms on their device** (or capture `adb logcat` / screen checks with authorization on synthetic folders) before rewriting blindly.
- Likely hotspots to inspect and verify first:
  1. **Folder selection & permissions** ([`RepairScreen.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/ui/RepairScreen.kt), [`MainActivity.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/MainActivity.kt)):
     - Ensure `MANAGE_EXTERNAL_STORAGE` grant return updates state reliably on resume.
     - Add a real folder picker / browsable folder list instead of relying mostly on hardcoded chips + manual typing.
     - Surface exact failure reasons (permission denied, missing folder, root denied, empty scan) inline on each card — not just a fleeting Snackbar!
  2. **MediaStore Sync & Photo Picker** ([`MediaSyncEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/MediaSyncEngine.kt), [`PhotoPickerEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/PhotoPickerEngine.kt)):
     - Verify `RELATIVE_PATH LIKE` query formatting on Android 13–16 / HyperOS (watch trailing `/` quirks and root folder scans where `relative.isEmpty()`).
     - Verify `MediaScannerConnection.scanFile` actually inserts/updates rows and reports real before/after counts.
     - Check `.nomedia` scanning speed and whether `MediaProvider` `content call ... scan_volume` works cleanly with the user's root manager / ROM.
     - Note: root-only actions currently fail silently behind disabled buttons or generic messages if `RootBridge.checkRoot()` returns false; show clear diagnostic detail (what failed, stderr, exit code).
  3. **Timestamp Repair** ([`TimestampEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/TimestampEngine.kt)):
     - Test real EXIF / MP4 / Pixel / HyperOS / WhatsApp files on device.
     - Check timezone handling, `DATE_TAKEN` vs `DATE_MODIFIED` in MediaStore (note: `MediaScannerConnection.scanFile` reads mtime for `DATE_MODIFIED`, not always `DATE_TAKEN`), and `touch -d @<epoch>` toybox compatibility under KernelSU.
  4. **Permissions, UID/GID & SELinux Repair** ([`PermissionEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/PermissionEngine.kt)):
     - Verify `stat -c`, `chown`, `chmod`, `restorecon`, and `pm list packages -U --user 0` output formats on target ROM / toybox.
     - Note: `Android/data` and `Android/obb` use FUSE / sdcardfs / bind mounts — validate whether `/data/media/0/Android/data/<pkg>` changes show up immediately or require remount/app restart.
  5. **Cleanup & Power Tools** ([`CleanupEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/CleanupEngine.kt), [`PowerToolsEngine.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/engines/PowerToolsEngine.kt)):
     - Verify cancellation support, progress feedback (not just an indeterminate bar on large folders), and real error reporting.
     - Add actionable output (e.g., open/quarantine individual items, not only all-or-nothing bulk buttons).
  6. **Root Backend (`libsu`)** ([`RootBridge.kt`](android/src/main/java/io/github/docfaizal/restoredoctor/core/RootBridge.kt)):
     - User is unlocking bootloader and moving to a **KernelSU fork** (KernelSU / KernelSU-Next / SukiSU). Test `FLAG_MOUNT_MASTER` + manager detection + shell timeouts on the actual KernelSU fork, AND keep non-root mode genuinely useful for basic checks.
     - Remember: `RootBridge.isRootGranted()` calls `Shell.getShell().isRoot`, which can block or cache a negative result if called before root is granted in the manager! Make sure users can force a clean retry/re-prompt.

## Existing Source Map

- Core: `core/RootBridge.kt`, `core/StorageScope.kt`, `core/UndoLog.kt`
- Engines: `engines/MediaSyncEngine.kt`, `engines/PhotoPickerEngine.kt`, `engines/TimestampEngine.kt`, `engines/PermissionEngine.kt`, `engines/CleanupEngine.kt`, `engines/PowerToolsEngine.kt`
- UI: `MainActivity.kt`, `ui/DoctorTheme.kt`, `ui/DoctorViewModel.kt`, `ui/RepairScreen.kt`, `ui/RootToolsScreen.kt`, `ui/HistoryScreen.kt`
- Tests: `src/test/.../TimestampParserTest.kt`, `StorageScopeTest.kt`, `CleanupRulesTest.kt` (11 passing JVM tests)

## Environment, Build & Safety Rules

- **Zero local build bloat:** Do **not** install JDK, Gradle, Android SDK/NDK, Android Studio, Node/npm, Rustup, MSVC, Docker, or WSL locally. Build, lint, test, sign, and Repomix exclusively on GitHub Actions.
- **Anti-429 Maven setup:** Keep `MavenCentralGCS` (`https://maven-central.storage-download.googleapis.com/maven2/`) primary in `android/settings.gradle.kts`, keep `google()`/`gradlePluginPortal()`/`JitPack` content-filtered, and keep `LockMode.STRICT` with `android/gradle.lockfile` updated in CI when changing dependencies.
- **Build & sign commands:**
  ```powershell
  # Debug CI runs automatically on push to main/branches touching android/**
  # Signed R8 release:
  gh workflow run android.yml --repo docfaizal/RestoreDoctor --ref main -f profile=release -f sign_release=true
  # Download artifacts / reports / Repomix packs:
  & .\RestoreDoctor\.github\scripts\Get-BuildArtifacts.ps1 -Repository docfaizal/RestoreDoctor -Commit <full-sha> -Workflow android.yml -RunId <id>
  & .\RestoreDoctor\.github\scripts\Get-BuildArtifacts.ps1 -Repository docfaizal/RestoreDoctor -Commit <full-sha> -Workflow repomix.yml
  ```
- **Device safety:** Test only on synthetic folders with explicit authorization. Never touch personal media/backups, never remount `/system`/`/vendor`/`/product` read-write, never run `echo 3 > /proc/sys/vm/drop_caches`, and consult `%USERPROFILE%\.gemini\config\rules\hyperos_rea.md` before POCO X7 Pro work.
- **Future separate project:** Rewriting `Alex4SSB/ADB-Explorer` (or its fast direct-sync engine) in Rust (`egui`/`gpui`) using `Agent-Dev-Template` — do not mix into `RestoreDoctor`.

## Starter Prompt for the Next Agent

> Read `handoff.md`, `AGENTS.md`, and `STATUS.md` in `docfaizal/RestoreDoctor`. Ask me what exact features are failing on my device (and whether I have KernelSU root active yet). First switch the UI to a crisp **Material 3 AMOLED Black** (`#000000`) theme with high contrast and inline error/status feedback, then diagnose and fix one post-restore workflow at a time with real verification on synthetic folders. Keep all builds on GitHub Actions with `LockMode.STRICT` and the existing `android-release-signing` key.
