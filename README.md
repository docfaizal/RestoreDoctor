# RestoreDoctor

Clean, lightweight, root-capable Kotlin Android utility for diagnosing and repairing **post-restore & new-ROM quirks** — built with Jetpack Compose Material 3, `topjohnwu/libsu` (KernelSU / Magisk / APatch), and cloud-first GitHub Actions builds.

## Features

- **MediaStore Sync & Repair** — Detects files missing from MediaStore, ghost rows, and `DATE_MODIFIED` drift; runs verified batch rescans; root-only full `external_primary` scan and safe MediaProvider index cache rebuild.
- **Photo Picker & `.nomedia` Fix** — Finds active `.nomedia` blockers hiding restored media, toggles them reversibly with Undo, and checks MediaStore version & CloudMediaProvider status.
- **Timestamp Repair** — Restores flattened modification dates from EXIF (`androidx.exifinterface`), video metadata (`MediaMetadataRetriever`), or filename patterns (`IMG_YYYYMMDD_HHMMSS`, `PXL_`, `Screenshot_`, WhatsApp `IMG-YYYYMMDD-WA...`) and rescans MediaStore.
- **Permissions, UID/GID & SELinux Repair (root)** — Compares `Android/data`, `Android/obb`, and `Android/media` ownership against installed package UIDs and fixes with `chown`, `chmod`, and `restorecon -RF`.
- **Leftovers & Orphans** — Detects `.fenrir-*` staging folders, `.tmp`/`.partial` leftovers, empty directories, broken symlinks, and orphaned `Android/data|obb|media/<pkg>` folders; quarantines safely (never silently deletes).
- **Root Power Tools** — Zero-byte/corrupt media check, extension/header mismatch sniffer (WebP/HEIC/PNG/MP4/JPG), fast size + partial SHA-256 duplicate finder, multi-user / Dual Apps (`/data/media/999`) inspector, MediaProvider DB stats, and post-ROM `bg-dexopt-job`.
- **History & Undo** — Local audit log with one-tap Undo and clipboard diagnostic summary export.

## Build & Sign

All builds run on GitHub Actions using Google's GCS Maven Central mirror (no HTTP 429 limits) and automatic Repomix packs for web chat planning. See [AGENTS.md](AGENTS.md) and [STATUS.md](STATUS.md).
