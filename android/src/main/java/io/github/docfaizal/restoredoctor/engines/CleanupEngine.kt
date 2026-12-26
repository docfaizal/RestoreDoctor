package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import android.content.pm.PackageManager
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import io.github.docfaizal.restoredoctor.core.UndoKind
import io.github.docfaizal.restoredoctor.core.UndoLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

enum class LeftoverKind {
    STAGING_DIR,
    TEMP_FILE,
    EMPTY_DIR,
    BROKEN_SYMLINK,
    ORPHAN_APP_DIR,
}

data class LeftoverItem(
    val path: String,
    val kind: LeftoverKind,
    val sizeBytes: Long,
    val reason: String,
    val requiresRoot: Boolean,
)

object CleanupRules {
    private val fenrirStageRegex = Regex("""^\.fenrir-[A-Za-z0-9]{8}$""")
    private val tempSuffixes = listOf(".tmp", ".partial", ".crdownload", ".bak~", ".part")

    fun isStagingDirName(name: String): Boolean = fenrirStageRegex.matches(name)

    fun isTempFileName(name: String): Boolean {
        val lower = name.lowercase()
        return tempSuffixes.any { lower.endsWith(it) }
    }

    fun isLikelyPackageFolder(name: String): Boolean {
        if (name.length < 3 || !name.contains('.') || name.startsWith('.')) return false
        return name.matches(Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$"""))
    }
}

/**
 * Finds post-restore leftovers:
 * - Interrupted `.fenrir-*` staging directories
 * - `.tmp` / `.partial` / `.part` leftovers
 * - Empty folders & broken symlinks
 * - Orphaned `Android/data|obb|media/<pkg>` folders for uninstalled apps
 *
 * Moves items to a reversible `.restoredoctor-quarantine` folder (never silently deletes!).
 */
object CleanupEngine {
    private const val MAX_ITEMS = 30_000

    suspend fun scan(context: Context, scope: Path): List<LeftoverItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<LeftoverItem>()
        val populated = HashSet<Path>()
        var visited = 0

        if (Files.isDirectory(scope, NOFOLLOW_LINKS) && !StorageScope.isAndroidRestricted(scope)) {
            Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_ITEMS) return FileVisitResult.TERMINATE
                    populated.add(dir.parent)
                    val name = dir.fileName?.toString().orEmpty()
                    if (name == ".restoredoctor-quarantine") return FileVisitResult.SKIP_SUBTREE
                    if (StorageScope.isAndroidRestricted(dir)) return FileVisitResult.SKIP_SUBTREE
                    if (CleanupRules.isStagingDirName(name)) {
                        out.add(
                            LeftoverItem(
                                path = dir.toString(),
                                kind = LeftoverKind.STAGING_DIR,
                                sizeBytes = 0L,
                                reason = "Interrupted backup/restore staging directory",
                                requiresRoot = false,
                            )
                        )
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_ITEMS) return FileVisitResult.TERMINATE
                    populated.add(file.parent)
                    val name = file.fileName?.toString().orEmpty()
                    if (Files.isSymbolicLink(file) && Files.notExists(file)) {
                        out.add(
                            LeftoverItem(
                                path = file.toString(),
                                kind = LeftoverKind.BROKEN_SYMLINK,
                                sizeBytes = 0L,
                                reason = "Broken symlink (target missing)",
                                requiresRoot = false,
                            )
                        )
                    } else if (attrs.isRegularFile && CleanupRules.isTempFileName(name)) {
                        out.add(
                            LeftoverItem(
                                path = file.toString(),
                                kind = LeftoverKind.TEMP_FILE,
                                sizeBytes = attrs.size(),
                                reason = "Temporary leftover file (${attrs.size()} B)",
                                requiresRoot = false,
                            )
                        )
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc == null && dir != scope && !populated.remove(dir)) {
                        val name = dir.fileName?.toString().orEmpty()
                        if (name != ".restoredoctor-quarantine" && !StorageScope.isAndroidRestricted(dir)) {
                            out.add(
                                LeftoverItem(
                                    path = dir.toString(),
                                    kind = LeftoverKind.EMPTY_DIR,
                                    sizeBytes = 0L,
                                    reason = "Empty directory",
                                    requiresRoot = false,
                                )
                            )
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    populated.add(file.parent)
                    return FileVisitResult.CONTINUE
                }
            })
        }

        // Check orphaned Android/data|obb|media folders when root is available
        if (RootBridge.isRootGranted()) {
            out.addAll(findOrphanedAppFolders(context))
        }

        out
    }

    private fun findOrphanedAppFolders(context: Context): List<LeftoverItem> {
        val installed = HashSet<String>()
        val pmOut = RootBridge.exec("pm list packages --user 0")
        if (pmOut.isSuccess) {
            pmOut.stdout.forEach { line ->
                if (line.startsWith("package:")) installed.add(line.removePrefix("package:").trim())
            }
        }
        if (installed.isEmpty()) {
            runCatching {
                @Suppress("DEPRECATION")
                context.packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                    .forEach { installed.add(it.packageName) }
            }
        }
        if (installed.isEmpty()) return emptyList()

        val found = ArrayList<LeftoverItem>()
        for (base in listOf("/data/media/0/Android/data", "/data/media/0/Android/obb", "/data/media/0/Android/media")) {
            val res = RootBridge.exec("ls -1 ${RootBridge.quote(base)} 2>/dev/null")
            for (entry in res.stdout) {
                val pkg = entry.trim()
                if (!CleanupRules.isLikelyPackageFolder(pkg)) continue
                if (pkg !in installed) {
                    val full = "$base/$pkg"
                    val sizeKb = RootBridge.exec("du -sk ${RootBridge.quote(full)} 2>/dev/null")
                        .stdout.firstOrNull()?.split('\t')?.firstOrNull()?.toLongOrNull() ?: 0L
                    found.add(
                        LeftoverItem(
                            path = full,
                            kind = LeftoverKind.ORPHAN_APP_DIR,
                            sizeBytes = sizeKb * 1024L,
                            reason = "App not installed on user 0 (~${sizeKb / 1024} MB)",
                            requiresRoot = true,
                        )
                    )
                }
            }
        }
        return found
    }

    suspend fun quarantine(items: List<LeftoverItem>, undoLog: UndoLog): String = withContext(Dispatchers.IO) {
        var moved = 0
        var failed = 0
        for (item in items) {
            val ok = runCatching {
                require(!StorageScope.isForbiddenSystemPath(item.path)) { "Refusing system path." }
                val src = Paths.get(item.path)
                val target = src.resolveSibling(".${src.fileName}.rd-quarantined")
                if (item.requiresRoot) {
                    check(RootBridge.isRootGranted()) { "Root required." }
                    val res = RootBridge.exec(
                        "mv -n -- ${RootBridge.quote(item.path)} ${RootBridge.quote(target.toString())}"
                    )
                    check(res.isSuccess) { res.errText }
                } else {
                    Files.move(src, target)
                }
                undoLog.record(
                    kind = UndoKind.RENAME,
                    summary = "Quarantined ${item.kind.name}: ${src.fileName}",
                    targetPath = src.parent.toString(),
                    previousValue = item.path,
                    newValue = target.toString(),
                    usedRoot = item.requiresRoot,
                )
            }.isSuccess
            if (ok) moved++ else failed++
        }
        "Quarantined $moved item(s), $failed failed (reversible from Log tab)."
    }
}
