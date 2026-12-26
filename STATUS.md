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

## Phase 1 — AMOLED Black theme + honest UI foundation (December 26, 2026)

Branch `fix/amoled-ui-foundation` (`7e936e6`…`b7e23ae`), **not merged yet — device verification pending.**

- Always-black Material 3 theme (`#000000` background/surface, tonal cards `#0A0A0A` / `#121212` / `#181818` with `#222222` hairline borders, text `#F5F5F5` / `#A3A3A3`, teal accent `#5EEAD4`), dark window theme with transparent system bars, adaptive launcher icon.
- Screen state moved into a real `DoctorViewModel` (survives rotation). One job at a time with a progress line and Cancel. Every job reports on its own card with the real reason (stderr, exit code) and a Copy button; the snackbar only carries confirmations.
- Root: cached-shell retry (`RootBridge.resetRootSession`), a separate 15-minute shell for long jobs, `ShellResult.failureReason()` in plain language. Root-only buttons stay visible and say what is missing.
- Target folder is validated live (missing / restricted / All Files Access off) on the Folder card instead of reporting "all healthy".
- `OpLog` activity log (commands, exit codes, elapsed time) on the History tab, and a read-only **Root diagnostics** card.
- Synthetic test folder: `tools/rd_test_folder.py` (needs Pillow) builds `RestoreDoctor_TEST` with a `manifest.json` of expected results; `tools/rd_test_folder.sh` pushes, inspects and removes it over adb.
- Cloud: debug run `51951169391` (23 unit tests passed, lint 0 errors) and signed release run `51951725589`, both on `b7e23ae`. APK SHA-256 `e3531076a955d1507e7296fc58e3154c43a084a2a233775c6df2472cce1ce7ef`, signer `6c7376a5…50634`.
- **Not done yet:** engine fixes — media rescan with before/after counts, automatic rescan after `.nomedia`, batch Undo entries, ownership rules learned from the phone, removal of `|| true` failure masking, long jobs on the 15-minute shell, folder browser, leftovers review list. See `handoff.md`.

## Next

- **Device Checkpoint 1:** install the signed `b7e23ae` build on the Poco (DirtyFrag + KernelSU-Next), screenshot every tab to confirm true black, run Root diagnostics, push the test folder and take a baseline scan.
- Then fix one workflow at a time, verifying each on the synthetic folder: folder browser → root engine → Gallery index / `.nomedia` → dates + batch Undo → ownership → leftovers → power tools.
- Port the Agent-Dev-Template improvements (lockfile refresh option, build identity in `versionName`, readable release traces, `#requires -Version 7` on the PowerShell scripts, device-safety block in AGENTS.md).
