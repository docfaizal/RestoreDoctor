#!/bin/sh
# RestoreDoctor synthetic test folder: push, inspect and remove it on the phone.
#
# Runs on the PC (Git Bash) over adb. POSIX sh only, LF line endings.
#   rd_test_folder.sh devices            list connected phones
#   rd_test_folder.sh facts              read-only device facts (ground truth)
#   rd_test_folder.sh push <folder>      push a generated RestoreDoctor_TEST folder
#   rd_test_folder.sh index              what the Gallery index knows about the test folder
#   rd_test_folder.sh ghost              root-delete ONE test photo to create a stale row
#   rd_test_folder.sh clean              remove the test folder
#
# Safety: every write is confined to Download/RestoreDoctor_TEST. "facts" only reads.
# Never run anything here that touches partitions, drop_caches, settings or a reboot.

set -u

DEV=/sdcard/Download/RestoreDoctor_TEST
LOW=/data/media/0/Download/RestoreDoctor_TEST
URI=content://media/external
LIKE="relative_path LIKE 'Download/RestoreDoctor_TEST%'"

# Feeds a script to a root shell on the phone (stdin -> su -c sh).
root_sh() {
    adb shell su -c sh
}

has_root() {
    adb shell "su -c id" 2>/dev/null | grep -q "uid=0"
}

query() {
    # $1 = images/media | video/media | audio/media, $2 = projection
    adb shell "content query --uri $URI/$1 --projection $2 --where \"$LIKE\"" 2>/dev/null
}

count_rows() {
    grep -c "Row:" || true
}

devices() {
    adb devices -l
}

facts() {
    echo "== device =="
    for p in ro.product.model ro.product.brand ro.product.device ro.build.version.release \
        ro.build.version.sdk ro.build.version.security_patch ro.build.fingerprint ro.hardware; do
        printf '%s = %s\n' "$p" "$(adb shell getprop "$p" | tr -d '\r')"
    done
    echo "== adb shell =="
    adb shell "id; uname -r; getenforce" | tr -d '\r'
    echo "== root from adb shell =="
    if has_root; then
        echo "root: yes"
    else
        echo "root: no (KernelSU Next may not allow adb shell; the app itself can still be granted root)"
        return 0
    fi
    echo "== shared storage ownership (healthy reference) =="
    root_sh <<'EOF'
for d in /data/media/0 /data/media/0/DCIM /data/media/0/Pictures /data/media/0/Download \
    /data/media/0/Android/data /data/media/0/Android/obb /data/media/0/Android/media; do
    stat -c '%u:%g %U:%G %a %C %n' "$d" 2>&1
done
echo "== app folder samples (owner, mode, label) =="
for base in data obb media; do
    ls -1 "/data/media/0/Android/$base" 2>/dev/null | head -4 | while read -r p; do
        stat -c '%u:%g %U:%G %a %C %n' "/data/media/0/Android/$base/$p"
    done
done
echo "== a shared-storage file =="
find /data/media/0/DCIM /data/media/0/Pictures -maxdepth 2 -type f 2>/dev/null | head -3 | while read -r f; do
    stat -c '%u:%g %U:%G %a %C %n' "$f"
done
echo "== user media dirs =="
ls -1 /data/media
echo "== tools =="
for t in chown chmod restorecon touch stat find du content pm; do
    printf '%s: ' "$t"
    command -v "$t" || echo MISSING
done
echo "toybox touch -d @ support:"
touch -d @1700000000 /data/local/tmp/rd_touch_probe 2>&1 && stat -c '%y' /data/local/tmp/rd_touch_probe && rm -f /data/local/tmp/rd_touch_probe
echo "== media provider =="
pm path com.google.android.providers.media.module 2>/dev/null || pm path com.android.providers.media.module 2>/dev/null
echo "packages (user 0): $(pm list packages -U --user 0 | wc -l)"
pm list packages -U --user 0 | head -3
echo "== root manager =="
ls -1 /data/adb 2>/dev/null | head -10
for pkg in me.weishu.kernelsu.next me.weishu.kernelsu me.weishu.sukisu.ultra me.bmax.apatch com.topjohnwu.magisk; do
    pm path "$pkg" 2>/dev/null | head -1
done
echo "== mount namespace (init vs this shell) =="
readlink /proc/1/ns/mnt
readlink /proc/self/ns/mnt
EOF
}

push() {
    src="$1"
    if [ ! -d "$src" ]; then
        echo "not a folder: $src" >&2
        exit 2
    fi
    adb shell "mkdir -p $DEV"
    adb push "$src/." "$DEV/" | tail -1
    adb shell "sh $DEV/.rd_set_dates.sh" | tr -d '\r'
    echo "== dates on phone (should match manifest.json) =="
    adb shell "ls -l $DEV/dated $DEV/hidden" | tr -d '\r'
    index
}

index() {
    echo "== Gallery index rows for the test folder =="
    for collection in images/media video/media audio/media; do
        printf '%s: %s\n' "$collection" "$(query "$collection" _id:_display_name | count_rows)"
    done
    echo "-- images (name, date_taken, date_modified) --"
    query images/media _display_name:relative_path:date_taken:date_modified | sed -E 's/^Row: [0-9]+ //' | tr -d '\r' | head -40
}

ghost() {
    echo "== before =="
    adb shell "ls -l $DEV/ghost/" | tr -d '\r'
    query images/media _display_name:relative_path | grep gone_soon | tr -d '\r'
    echo "== root-deleting the one test photo =="
    root_sh <<EOF
rm -f "$LOW/ghost/gone_soon.jpg" && echo "deleted (root): $LOW/ghost/gone_soon.jpg"
EOF
    echo "== after =="
    adb shell "ls -l $DEV/ghost/" | tr -d '\r'
    query images/media _display_name:relative_path | grep gone_soon | tr -d '\r'
}

clean() {
    adb shell "rm -rf $DEV"
    adb shell "ls -d $DEV 2>/dev/null || echo 'test folder removed'" | tr -d '\r'
    echo "remaining index rows: $(query images/media _id | count_rows)"
}

case "${1:-}" in
    devices) devices ;;
    facts) facts ;;
    push) push "${2:-}" ;;
    index) index ;;
    ghost) ghost ;;
    clean) clean ;;
    *)
        sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'
        exit 2
        ;;
esac
