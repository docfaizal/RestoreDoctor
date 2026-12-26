#!/usr/bin/env python3
"""Builds a throwaway test folder for verifying RestoreDoctor on a real phone.

Usage:
    python tools/rd_test_folder.py <output_dir>

Creates <output_dir>/RestoreDoctor_TEST containing small synthetic files whose
every property is known in advance (see manifest.json), so each RestoreDoctor
workflow can be checked against exact expected results. No personal data is used.

The folder is meant to be pushed to the phone's shared storage at
Download/RestoreDoctor_TEST and removed afterwards (tools/rd_test_folder.sh).

Requires Pillow (already installed on this PC); nothing else.
"""

from __future__ import annotations

import json
import os
import shutil
import sys
import time
from datetime import datetime, timedelta, timezone

from PIL import Image

TZ = timezone(timedelta(hours=5, minutes=30))  # Asia/Kolkata
TZ_TEXT = "+05:30"
MEDIA_EXT = {".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".avif", ".gif", ".bmp", ".dng", ".raw",
             ".mp4", ".mkv", ".mov", ".webm", ".avi", ".3gp", ".m4v", ".ts",
             ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav"}


def epoch(text: str) -> int:
    """EXIF-style local time (YYYY:MM:DD HH:MM:SS) in the phone's zone -> epoch seconds."""
    return int(datetime.strptime(text, "%Y:%m:%d %H:%M:%S").replace(tzinfo=TZ).timestamp())


def save_jpeg(path: str, color: tuple[int, int, int], exif_local: str | None = None) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    image = Image.new("RGB", (96, 64), color)
    extra: dict = {}
    if exif_local:
        exif = Image.Exif()
        # Android reads the date and its UTC offset from the Exif sub-IFD (0x8769), not IFD0.
        sub = exif.get_ifd(0x8769)
        sub[0x9003] = exif_local  # DateTimeOriginal
        sub[0x9004] = exif_local  # DateTimeDigitized
        sub[0x9011] = TZ_TEXT     # OffsetTimeOriginal
        sub[0x9012] = TZ_TEXT     # OffsetTimeDigitized
        exif[0x0132] = exif_local  # DateTime
        extra["exif"] = exif.tobytes()
    image.save(path, "JPEG", quality=80, **extra)


def build(root: str) -> dict:
    now = int(time.time())
    restore_day = now  # what a flatten-everything restore looks like
    entries: list[dict] = []

    def note(rel: str, *, kind: str, mtime: int, expect: dict, exif_local: str | None = None) -> str:
        path = os.path.join(root, rel)
        entries.append({
            "path": rel,
            "kind": kind,
            "exif_local": exif_local,
            "exif_epoch": epoch(exif_local) if exif_local else None,
            "mtime_epoch": mtime,
            "expect": expect,
        })
        return path

    # 1. dated/: real EXIF dates, file date flattened to the restore day -> date repair candidates
    for index, (local, color) in enumerate([
        ("2023:05:01 10:20:30", (200, 30, 30)),
        ("2023:05:01 10:21:05", (30, 200, 30)),
        ("2023:06:15 18:45:00", (30, 30, 200)),
        ("2024:01:02 07:05:09", (200, 200, 30)),
    ], start=1):
        save_jpeg(note(f"dated/DSC_{index:04d}.jpg", kind="image", mtime=restore_day,
                       expect={"date_candidate": True, "indexed": True}, exif_local=local), color, local)

    # 2. dated/OK_0001.jpg: EXIF date matches the file date -> must NOT be a candidate
    ok_local = "2023:07:20 12:00:00"
    ok_epoch = epoch(ok_local)
    save_jpeg(note("dated/OK_0001.jpg", kind="image", mtime=ok_epoch,
                   expect={"date_candidate": False, "indexed": True}, exif_local=ok_local), (90, 90, 90), ok_local)

    # 3. names/: no EXIF; the date has to come from the file name
    save_jpeg(note("names/IMG-20240520-WA0012.jpg", kind="image", mtime=restore_day,
                   expect={"date_candidate": True, "date_epoch": epoch("2024:05:20 12:00:00"), "indexed": True}),
              (10, 10, 10))
    save_jpeg(note("names/PXL_20241201_080512345.jpg", kind="image", mtime=restore_day,
                   expect={"date_candidate": True, "date_epoch": epoch("2024:12:01 08:05:12"), "indexed": True}),
              (20, 20, 20))
    save_jpeg(note("names/vacation_photo.jpg", kind="image", mtime=restore_day,
                   expect={"date_candidate": False, "indexed": True}), (30, 30, 30))

    # 4. hidden/: an active .nomedia marker keeps these out of the Gallery index
    for index in range(1, 4):
        save_jpeg(note(f"hidden/H_{index:04d}.jpg", kind="image", mtime=restore_day,
                       expect={"date_candidate": True, "indexed": False, "indexed_after_unhide": True},
                       exif_local=f"2023:08:0{index} 09:30:00"), (40 * index, 120, 120), f"2023:08:0{index} 09:30:00")

    # 5. dups/: three byte-identical files in two folders, plus one different file
    save_jpeg(os.path.join(root, "dups/orig.jpg"), (170, 60, 200))
    shutil.copyfile(os.path.join(root, "dups/orig.jpg"), os.path.join(root, "dups/orig (1).jpg"))
    os.makedirs(os.path.join(root, "dups/sub"), exist_ok=True)
    shutil.copyfile(os.path.join(root, "dups/orig.jpg"), os.path.join(root, "dups/sub/copy_of_orig.jpg"))
    save_jpeg(note("dups/other.jpg", kind="image", mtime=restore_day, expect={"duplicate": False, "indexed": True}),
              (60, 200, 200))
    for rel in ("dups/orig.jpg", "dups/orig (1).jpg", "dups/sub/copy_of_orig.jpg"):
        note(rel, kind="image", mtime=restore_day, expect={"duplicate": True, "duplicate_group_size": 3, "indexed": True})

    # 6. broken/: empty file and wrong extension
    broken_zero = note("broken/zero.jpg", kind="image", mtime=restore_day,
                       expect={"integrity": "zero-byte", "indexed": "maybe"})
    save_jpeg(broken_zero, (0, 0, 0))
    open(broken_zero, "wb").close()
    broken_png = note("broken/png_named.jpg", kind="image", mtime=restore_day,
                      expect={"integrity": "extension-mismatch", "indexed": "maybe"})
    Image.new("RGB", (32, 32), (0, 128, 255)).save(broken_png, "PNG")

    # 7. leftovers/: what an interrupted backup/restore leaves behind
    os.makedirs(os.path.join(root, "leftovers/.fenrir-Ab12Cd34"), exist_ok=True)
    note("leftovers/.fenrir-Ab12Cd34", kind="dir", mtime=restore_day, expect={"leftover": "STAGING_DIR"})
    with open(os.path.join(root, "leftovers/.fenrir-Ab12Cd34/staging.bin"), "wb") as handle:
        handle.write(b"\x00" * 4096)
    note("leftovers/.fenrir-Ab12Cd34/staging.bin", kind="file", mtime=restore_day, expect={"leftover": "inside-staging"})
    with open(os.path.join(root, "leftovers/report.tmp"), "w", encoding="ascii") as handle:
        handle.write("temporary\n")
    note("leftovers/report.tmp", kind="file", mtime=restore_day, expect={"leftover": "TEMP_FILE"})
    with open(os.path.join(root, "leftovers/clip.mp4.part"), "wb") as handle:
        handle.write(b"\x00" * 1024)
    note("leftovers/clip.mp4.part", kind="file", mtime=restore_day, expect={"leftover": "TEMP_FILE"})
    os.makedirs(os.path.join(root, "leftovers/empty_folder"), exist_ok=True)
    note("leftovers/empty_folder", kind="dir", mtime=restore_day, expect={"leftover": "EMPTY_DIR"})

    # 8. ghost/: gets indexed on push; a later root delete leaves a stale Gallery row
    ghost_local = "2023:09:09 21:09:09"
    save_jpeg(note("ghost/gone_soon.jpg", kind="image", mtime=restore_day,
                   expect={"date_candidate": True, "indexed": True, "ghost_row_after_root_delete": True},
                   exif_local=ghost_local), (120, 80, 60), ghost_local)

    # The marker itself (hidden from the scanner's media count, so not a media entry)
    open(os.path.join(root, "hidden/.nomedia"), "wb").close()

    media = [e for e in entries if os.path.splitext(e["path"])[1].lower() in MEDIA_EXT]
    hidden = [e for e in media if e["path"].startswith("hidden/")]
    manifest = {
        "generated_at": datetime.now(TZ).isoformat(timespec="seconds"),
        "restore_day_epoch": restore_day,
        "device_path": "/sdcard/Download/RestoreDoctor_TEST",
        "summary": {
            "media_files_visible": len(media) - len(hidden),
            "media_files_hidden_by_nomedia": len(hidden),
            "date_candidates": sum(1 for e in media if e["expect"].get("date_candidate")),
            "date_not_candidates": sum(1 for e in media if e["expect"].get("date_candidate") is False),
            "duplicate_groups": 1,
            "duplicate_group_size": 3,
            "integrity_zero_byte": 1,
            "integrity_mismatch": 1,
            "leftovers": {"STAGING_DIR": 1, "TEMP_FILE": 2, "EMPTY_DIR": 1},
        },
        "entries": entries,
    }
    return manifest


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    out = os.path.abspath(sys.argv[1])
    root = os.path.join(out, "RestoreDoctor_TEST")
    if os.path.isdir(root):
        shutil.rmtree(root)
    os.makedirs(root)

    manifest = build(root)

    # adb push does not keep file dates, so this script restores them on the phone.
    lines = ["#!/system/bin/sh", "# Restores the intended file dates of the RestoreDoctor test folder.", "set -e"]
    for entry in manifest["entries"]:
        path = f"{manifest['device_path']}/{entry['path']}"
        if os.path.exists(os.path.join(root, entry["path"])):
            lines.append(f"touch -d @{entry['mtime_epoch']} '{path}' 2>/dev/null || true")
    lines.append("echo dates-restored")
    with open(os.path.join(root, ".rd_set_dates.sh"), "w", encoding="ascii", newline="\n") as handle:
        handle.write("\n".join(lines) + "\n")

    with open(os.path.join(root, "manifest.json"), "w", encoding="utf-8", newline="\n") as handle:
        json.dump(manifest, handle, indent=2)

    print(f"Created {root}")
    for key, value in manifest["summary"].items():
        print(f"  {key}: {value}")
    print("Files dated in EXIF are listed in manifest.json; verify against them, not by eye.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
