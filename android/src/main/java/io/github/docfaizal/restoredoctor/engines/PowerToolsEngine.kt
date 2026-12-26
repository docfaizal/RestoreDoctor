package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

data class HealthIssue(
    val title: String,
    val detail: String,
    val path: String,
)

data class PowerToolResult(
    val title: String,
    val summary: String,
    val items: List<HealthIssue> = emptyList(),
)

object MediaHeaderSniffer {
    fun detectFormat(header: ByteArray, length: Int): String? {
        if (length < 4) return null
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) return "jpg"
        if (length >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()
        ) return "png"
        if (length >= 12 && header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) return "webp"
        if (length >= 12 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase()
            return when {
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") -> "heic"
                brand.startsWith("avif") -> "avif"
                else -> "mp4"
            }
        }
        return null
    }

    fun isExtensionMismatch(fileName: String, detectedFormat: String?): Boolean {
        if (detectedFormat == null) return false
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val normalizedExt = if (ext == "jpeg") "jpg" else if (ext == "m4v" || ext == "mov") "mp4" else ext
        if (normalizedExt.isEmpty()) return false
        return normalizedExt != detectedFormat
    }
}

/**
 * Extra root-powered & post-ROM-migration diagnostics:
 * - Zero-byte / corrupted media detector
 * - MIME/extension mismatch sniffer (e.g. WebP/HEIC saved as .jpg)
 * - Fast size + partial SHA-256 duplicate media finder
 * - Multi-user / Dual Apps (/data/media/999, etc.) check
 * - ART dexopt status + optional quick compile
 */
object PowerToolsEngine {
    private const val MAX_FILES = 25_000

    suspend fun findCorruptAndMismatched(scope: Path): PowerToolResult = withContext(Dispatchers.IO) {
        if (!Files.isDirectory(scope, NOFOLLOW_LINKS) || StorageScope.isAndroidRestricted(scope)) {
            return@withContext PowerToolResult("Media Integrity", "Select a readable shared-storage folder.")
        }
        val issues = ArrayList<HealthIssue>()
        var checked = 0
        val buf = ByteArray(16)

        Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                return if (StorageScope.isAndroidRestricted(dir)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (++checked > MAX_FILES) return FileVisitResult.TERMINATE
                if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                val name = file.fileName.toString()
                if (!StorageScope.isMediaExtension(name)) return FileVisitResult.CONTINUE

                if (attrs.size() == 0L) {
                    issues.add(HealthIssue("Zero-byte file", "Empty media file (likely truncated restore)", file.toString()))
                    return FileVisitResult.CONTINUE
                }
                if (StorageScope.isImageExtension(name)) {
                    val read = runCatching {
                        Files.newInputStream(file).use { it.read(buf) }
                    }.getOrDefault(-1)
                    val detected = if (read > 0) MediaHeaderSniffer.detectFormat(buf, read) else null
                    if (MediaHeaderSniffer.isExtensionMismatch(name, detected)) {
                        issues.add(
                            HealthIssue(
                                "Extension mismatch",
                                "$name is actually $detected content",
                                file.toString(),
                            )
                        )
                    }
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })

        PowerToolResult(
            title = "Media Integrity & Mismatch",
            summary = if (issues.isEmpty()) "Checked $checked files — no zero-byte or mismatched headers found."
            else "Found ${issues.size} issue(s) across $checked files.",
            items = issues.take(150),
        )
    }

    suspend fun findDuplicates(scope: Path): PowerToolResult = withContext(Dispatchers.IO) {
        if (!Files.isDirectory(scope, NOFOLLOW_LINKS) || StorageScope.isAndroidRestricted(scope)) {
            return@withContext PowerToolResult("Duplicate Finder", "Select a readable shared-storage folder.")
        }
        val bySize = HashMap<Long, MutableList<Path>>()
        var visited = 0

        Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                return if (StorageScope.isAndroidRestricted(dir)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (++visited > MAX_FILES) return FileVisitResult.TERMINATE
                if (!attrs.isRegularFile || attrs.size() < 4096L) return FileVisitResult.CONTINUE
                if (!StorageScope.isMediaExtension(file.fileName.toString())) return FileVisitResult.CONTINUE
                bySize.getOrPut(attrs.size()) { ArrayList() }.add(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })

        val issues = ArrayList<HealthIssue>()
        var reclaimableBytes = 0L
        for ((size, paths) in bySize) {
            if (paths.size < 2) continue
            val byHash = paths.groupBy { partialHash(it, size) }
            for ((hash, group) in byHash) {
                if (hash == null || group.size < 2) continue
                reclaimableBytes += size * (group.size - 1)
                issues.add(
                    HealthIssue(
                        title = "${group.size}× duplicate (${size / 1024} KB each)",
                        detail = group.joinToString("\n") { it.toString() },
                        path = group.first().toString(),
                    )
                )
            }
        }

        val mb = reclaimableBytes / (1024.0 * 1024.0)
        PowerToolResult(
            title = "Duplicate Media Finder",
            summary = if (issues.isEmpty()) "No duplicates found across $visited media files."
            else "${issues.size} duplicate group(s) (~${"%.1f".format(mb)} MB duplicated).",
            items = issues.take(100),
        )
    }

    private fun partialHash(path: Path, size: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(65_536)
        RandomAccessFile(path.toFile(), "r").use { raf ->
            val head = raf.read(chunk)
            if (head > 0) md.update(chunk, 0, head)
            if (size > 65_536L) {
                raf.seek((size - 65_536L).coerceAtLeast(0L))
                val tail = raf.read(chunk)
                if (tail > 0) md.update(chunk, 0, tail)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    suspend fun inspectMultiUserStorage(): PowerToolResult = withContext(Dispatchers.IO) {
        if (!RootBridge.isRootGranted()) {
            return@withContext PowerToolResult("Multi-User / Dual Apps", "Root is required to inspect /data/media/* users.")
        }
        val res = RootBridge.exec("ls -1 /data/media 2>/dev/null")
        val users = res.stdout.filter { it.matches(Regex("\\d+")) }
        val items = users.map { u ->
            val label = when (u) {
                "0" -> "Primary user (0)"
                "999" -> "Dual Apps / XSpace (999)"
                else -> "Secondary / Work profile ($u)"
            }
            val size = RootBridge.exec("du -sh /data/media/$u 2>/dev/null").stdout.firstOrNull().orEmpty()
            HealthIssue(label, size.ifBlank { "/data/media/$u" }, "/data/media/$u")
        }
        PowerToolResult(
            title = "Multi-User / Dual Apps Storage",
            summary = if (items.isEmpty()) "No user media directories detected." else "Found ${items.size} storage profile(s).",
            items = items,
        )
    }

    suspend fun runBackgroundDexopt(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(RootBridge.isRootGranted()) { "Root access is required." }
            val res = RootBridge.exec("cmd package bg-dexopt-job 2>&1")
            check(res.isSuccess || res.outText.contains("Success", ignoreCase = true)) {
                "bg-dexopt-job failed: ${res.outText} ${res.errText}".trim()
            }
            "Post-ROM ART optimization (bg-dexopt-job) completed.\n${res.outText.take(240)}"
        }
    }

    /**
     * Read-only facts about the root environment. Nothing here changes the phone:
     * it only runs ls / stat / id / getenforce style queries and one 28-second timeout probe.
     */
    @Suppress("DEPRECATION")
    suspend fun rootDiagnostics(context: Context): PowerToolResult = withContext(Dispatchers.IO) {
        val items = ArrayList<HealthIssue>()
        fun fact(title: String, detail: String) {
            items += HealthIssue(title, detail.trim(), "")
        }

        val managers = listOf(
            "me.weishu.kernelsu.next" to "KernelSU-Next",
            "me.weishu.kernelsu" to "KernelSU",
            "me.weishu.sukisu.ultra" to "SukiSU Ultra",
            "me.bmax.apatch" to "APatch",
            "com.topjohnwu.magisk" to "Magisk",
        )
        val installed = managers.mapNotNull { (pkg, name) ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0).versionName }
                .getOrNull()
                ?.let { version -> "$name $version ($pkg)" }
        }
        fact("Root manager app", installed.joinToString("\n").ifBlank { "none of the known managers is installed" })

        val granted = RootBridge.isRootGranted()
        if (!granted) {
            fact("Root shell", "not granted to RestoreDoctor")
            return@withContext PowerToolResult(
                title = "Root diagnostics",
                summary = "RestoreDoctor has no root shell, so only the manager app could be checked.",
                items = items,
            )
        }

        fact("Root shell", RootBridge.exec("id").outText)
        fact(
            "Mount view",
            RootBridge.exec(
                """
                a=$(readlink /proc/1/ns/mnt 2>/dev/null)
                b=$(readlink /proc/self/ns/mnt 2>/dev/null)
                if [ "${'$'}a" = "${'$'}b" ]; then echo "global (mount master)"; else echo "app namespace"; fi
                echo "init=${'$'}a"
                echo "shell=${'$'}b"
                """.trimIndent()
            ).outText,
        )
        fact("SELinux", RootBridge.exec("getenforce").outText)
        fact(
            "Tools on this ROM",
            RootBridge.exec(
                """
                for t in chown chmod restorecon touch stat find du content pm; do
                  printf '%s=' "${'$'}t"
                  command -v "${'$'}t" || echo MISSING
                done
                """.trimIndent()
            ).outText,
        )
        fact("KernelSU files", RootBridge.exec("ls -1 /data/adb 2>/dev/null | head -12; echo \"KSU=${'$'}KSU\"").outText.ifBlank { "none visible" })
        fact("User media dirs", RootBridge.exec("ls -1 /data/media 2>/dev/null").outText)
        fact(
            "Media provider package",
            RootBridge.exec("pm path com.google.android.providers.media.module 2>/dev/null || pm path com.android.providers.media.module 2>/dev/null").outText,
        )
        fact(
            "App data folders visible",
            RootBridge.exec("ls -1 /data/media/0/Android/data 2>/dev/null | wc -l").outText + " folders in /data/media/0/Android/data",
        )

        // Ground truth for the ownership repair: what healthy storage looks like on this ROM.
        fact(
            "Shared storage reference (uid:gid mode label)",
            RootBridge.exec(
                """
                for d in /data/media/0 /data/media/0/DCIM /data/media/0/Pictures /data/media/0/Download /data/media/0/Android/data /data/media/0/Android/obb /data/media/0/Android/media; do
                  stat -c '%u:%g %a %C %n' "${'$'}d" 2>&1
                done
                """.trimIndent()
            ).outText,
        )
        for (base in listOf("data", "obb", "media")) {
            fact(
                "Android/$base samples (uid:gid mode label)",
                RootBridge.exec(
                    "ls -1 /data/media/0/Android/$base 2>/dev/null | head -4 | while read -r p; do " +
                        "stat -c '%u:%g %a %C %n' \"/data/media/0/Android/$base/\$p\"; done",
                ).outText.ifBlank { "no folders visible" },
            )
        }

        // Shows what happens to a command that outruns the short shell's time limit.
        val probe = RootBridge.exec("sleep 28; echo finished")
        fact(
            "Short-command time limit",
            "a 28 s command on the ${RootBridge.SHORT_TIMEOUT_SEC} s shell returned exit ${probe.exitCode}, " +
                "output \"${probe.outText}\". " +
                if (probe.exitCode == 0) "It was not cut off." else "It was cut off, as designed; long jobs use the separate 15-minute shell.",
        )

        PowerToolResult(
            title = "Root diagnostics",
            summary = "Root is granted to RestoreDoctor. Facts below are read from the phone.",
            items = items,
        )
    }

    suspend fun inspectMediaProviderStats(): PowerToolResult = withContext(Dispatchers.IO) {
        if (!RootBridge.isRootGranted()) {
            return@withContext PowerToolResult("MediaProvider Inspector", "Root is required to inspect MediaProvider database stats.")
        }
        val res = RootBridge.exec(
            """
            pkg=com.google.android.providers.media.module
            pm path ${'$'}pkg >/dev/null 2>&1 || pkg=com.android.providers.media.module
            echo "Package: ${'$'}pkg"
            dumpsys package ${'$'}pkg 2>/dev/null | grep -E 'versionName=|lastUpdateTime=' | head -n 4
            du -sh /data/user/0/${'$'}pkg/databases 2>/dev/null || true
            """.trimIndent()
        )
        PowerToolResult(
            title = "MediaProvider Inspector",
            summary = res.outText.ifBlank { "No diagnostics returned." },
        )
    }
}
