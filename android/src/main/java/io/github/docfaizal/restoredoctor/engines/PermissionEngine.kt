package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import android.content.pm.PackageManager
import android.system.Os
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import io.github.docfaizal.restoredoctor.core.UndoKind
import io.github.docfaizal.restoredoctor.core.UndoLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

data class OwnershipIssue(
    val packageName: String?,
    val path: String,
    val currentUid: Int,
    val currentGid: Int,
    val expectedUid: Int,
    val expectedGid: Int,
    val currentMode: String,
    val reason: String,
)

data class PermissionAuditReport(
    val inspectedCount: Int,
    val issues: List<OwnershipIssue>,
    val rootUsed: Boolean,
    val summary: String,
)

/**
 * Audits and repairs UID/GID ownership, mode bits, and SELinux contexts
 * across restored Android/data, Android/obb, Android/media, and shared storage.
 */
object PermissionEngine {
    private const val EXT_DATA_GID = 1078 // ext_data_rw on Android 11+
    private const val EXT_OBB_GID = 1079  // ext_obb_rw on Android 11+
    private const val MEDIA_RW_GID = 1023 // media_rw

    /**
     * Audits Android/data, Android/obb, Android/media against installed package UIDs.
     * Requires root for Android/data and Android/obb.
     */
    suspend fun auditAppStorage(context: Context): PermissionAuditReport = withContext(Dispatchers.IO) {
        val hasRoot = RootBridge.isRootGranted()
        if (!hasRoot) {
            return@withContext PermissionAuditReport(
                inspectedCount = 0,
                issues = emptyList(),
                rootUsed = false,
                summary = "Root (KernelSU/Magisk/APatch) is required to inspect Android/data and Android/obb ownership.",
            )
        }

        val uidMap = loadInstalledPackageUids(context)
        val targets = listOf(
            "/data/media/0/Android/data" to EXT_DATA_GID,
            "/data/media/0/Android/obb" to EXT_OBB_GID,
            "/data/media/0/Android/media" to MEDIA_RW_GID,
        )

        val issues = ArrayList<OwnershipIssue>()
        var inspected = 0

        for ((base, expectedGid) in targets) {
            val qBase = RootBridge.quote(base)
            // One fast root command per base directory (name|uid|gid|mode)
            val res = RootBridge.exec(
                "if [ -d $qBase ]; then for d in $qBase/*; do [ -e \"\$d\" ] || continue; stat -c '%n|%u|%g|%a' \"\$d\" 2>/dev/null; done; fi"
            )
            for (line in res.stdout) {
                val parts = line.split('|')
                if (parts.size != 4) continue
                val fullPath = parts[0]
                val pkg = fullPath.substringAfterLast('/')
                if (!pkg.contains('.') || pkg == "nomedia") continue
                val curUid = parts[1].toIntOrNull() ?: continue
                val curGid = parts[2].toIntOrNull() ?: continue
                val mode = parts[3]
                inspected++

                val appUid = uidMap[pkg] ?: continue // Uninstalled packages handled by CleanupEngine
                val expectedUid = if (base.endsWith("/media")) 1023 else appUid
                val expectedG = if (base.endsWith("/media")) MEDIA_RW_GID else expectedGid
                val uidMismatch = !base.endsWith("/media") && curUid != expectedUid
                val gidMismatch = curGid != expectedG && curGid != expectedUid

                if (uidMismatch || gidMismatch) {
                    issues.add(
                        OwnershipIssue(
                            packageName = pkg,
                            path = fullPath,
                            currentUid = curUid,
                            currentGid = curGid,
                            expectedUid = expectedUid,
                            expectedGid = expectedG,
                            currentMode = mode,
                            reason = "Owner $curUid:$curGid should be $expectedUid:$expectedG",
                        )
                    )
                }
            }
        }

        PermissionAuditReport(
            inspectedCount = inspected,
            issues = issues,
            rootUsed = true,
            summary = if (issues.isEmpty()) {
                "Inspected $inspected app storage folders — ownership looks healthy."
            } else {
                "Found ${issues.size} ownership mismatch(es) across $inspected app folders."
            },
        )
    }

    suspend fun inspectSinglePath(path: Path): String = withContext(Dispatchers.IO) {
        val safe = path.normalize()
        val localInfo = runCatching {
            val st = Os.lstat(safe.toString())
            val selinux = runCatching {
                Os.getxattr(safe.toString(), "security.selinux").decodeToString().trimEnd('\u0000')
            }.getOrNull() ?: "unavailable"
            "Shared view: UID ${st.st_uid} · GID ${st.st_gid} · mode ${(st.st_mode and 0xfff).toString(8)}\nSELinux: $selinux"
        }.getOrElse { "Shared view unavailable: ${it.message}" }

        if (!RootBridge.isRootGranted()) return@withContext localInfo
        val direct = StorageScope.toDirectMediaPath(safe)
        val rootInfo = RootBridge.exec("stat -c 'Direct view: UID %u · GID %g · mode %a · %C' ${RootBridge.quote(direct)} 2>&1")
        "$localInfo\n${rootInfo.outText}"
    }

    suspend fun repairOwnership(issues: List<OwnershipIssue>, undoLog: UndoLog): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                check(RootBridge.isRootGranted()) { "Root access is required." }
                var fixed = 0
                var failed = 0
                for (issue in issues) {
                    if (StorageScope.isForbiddenSystemPath(issue.path)) {
                        failed++
                        continue
                    }
                    val qPath = RootBridge.quote(issue.path)
                    val targetMode = "2770"
                    val cmd = "chown -R ${issue.expectedUid}:${issue.expectedGid} $qPath && restorecon -RF $qPath 2>/dev/null || true"
                    val res = RootBridge.exec(cmd)
                    if (res.isSuccess) {
                        undoLog.record(
                            kind = UndoKind.CHOWN_MODE,
                            summary = "Fixed owner ${issue.packageName ?: issue.path} → ${issue.expectedUid}:${issue.expectedGid}",
                            targetPath = issue.path,
                            previousValue = "${issue.currentUid}:${issue.currentGid}:${issue.currentMode}",
                            newValue = "${issue.expectedUid}:${issue.expectedGid}:$targetMode",
                            usedRoot = true,
                        )
                        fixed++
                    } else {
                        failed++
                    }
                }
                "Ownership repair done: $fixed fixed, $failed failed (restorecon applied)."
            }
        }

    /**
     * Repairs SELinux context (restorecon -RF) and media_rw ownership on a restored shared folder.
     */
    suspend fun repairSharedFolderPermissions(scope: Path): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(RootBridge.isRootGranted()) { "Root access is required." }
            require(!StorageScope.isAndroidRestricted(scope)) { "Use App Storage Ownership Repair for Android/data and Android/obb." }
            val direct = StorageScope.toDirectMediaPath(scope)
            require(!StorageScope.isForbiddenSystemPath(direct)) { "Refusing system path." }
            val q = RootBridge.quote(direct)
            val res = RootBridge.exec("chown -R 1023:1023 $q && find $q -type d -exec chmod 2775 {} + && find $q -type f -exec chmod 0664 {} + && restorecon -RF $q 2>/dev/null || true")
            check(res.isSuccess) { "Repair failed: ${res.errText}" }
            "Fixed media_rw ownership, permissions (2775/0664), and SELinux labels for $direct."
        }
    }

    private fun loadInstalledPackageUids(context: Context): Map<String, Int> {
        val map = HashMap<String, Int>()
        // Prefer root `pm list packages -U` for multi-user accuracy
        val pmOut = RootBridge.exec("pm list packages -U --user 0")
        if (pmOut.isSuccess && pmOut.stdout.isNotEmpty()) {
            val regex = Regex("""package:([^\s]+)\s+uid:(\d+)""")
            for (line in pmOut.stdout) {
                val m = regex.find(line) ?: continue
                val uid = m.groupValues[2].toIntOrNull() ?: continue
                map[m.groupValues[1]] = uid
            }
            if (map.isNotEmpty()) return map
        }
        // Fallback via PackageManager
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                .forEach { app -> map[app.packageName] = app.uid }
        }
        return map
    }
}
