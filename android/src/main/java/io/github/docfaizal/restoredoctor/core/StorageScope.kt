package io.github.docfaizal.restoredoctor.core

import android.os.Environment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/**
 * Safe path validation & storage scope helpers.
 * Refuses path traversal, null bytes, and physical system partitions.
 */
object StorageScope {
    val sharedRoot: Path
        get() = Environment.getExternalStorageDirectory().toPath().normalize()

    val commonFolders: List<String> = listOf(
        "DCIM",
        "DCIM/Camera",
        "Pictures",
        "Movies",
        "Download",
        "Music",
        "Android/media",
        "Android/data",
        "Android/obb",
    )

    private val forbiddenPrefixes = listOf(
        "/system",
        "/vendor",
        "/product",
        "/odm",
        "/system_ext",
        "/dev/block",
        "/proc",
        "/sys",
    )

    fun isValidRelativeInput(input: String): Boolean {
        if (input.isBlank() || input.startsWith('/') || '\u0000' in input) return false
        return input.split('/').all { part ->
            part.isNotEmpty() && part != "." && part != ".."
        }
    }

    fun resolveShared(relative: String): Path {
        val cleaned = relative.trim().trim('/')
        require(isValidRelativeInput(cleaned)) {
            "Enter a safe relative path like DCIM/Camera or Pictures."
        }
        val resolved = sharedRoot.resolve(cleaned).normalize()
        require(resolved.startsWith(sharedRoot)) {
            "Path escapes shared storage."
        }
        return resolved
    }

    fun isAndroidRestricted(path: Path): Boolean {
        val raw = path.normalize().toString().replace('\\', '/')
        val relative = when {
            raw.startsWith("/data/media/") -> raw.removePrefix("/data/media/").substringAfter('/', "")
            raw.startsWith("/storage/emulated/") -> raw.removePrefix("/storage/emulated/").substringAfter('/', "")
            else -> runCatching {
                val root = sharedRoot
                if (path.normalize().startsWith(root)) root.relativize(path.normalize()).toString().replace('\\', '/') else ""
            }.getOrDefault("")
        }
        val parts = relative.split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) return false
        return parts[0].equals("Android", ignoreCase = true) &&
            (parts[1].equals("data", ignoreCase = true) || parts[1].equals("obb", ignoreCase = true))
    }

    fun isForbiddenSystemPath(rawPath: String): Boolean {
        val normalized = File(rawPath).toPath().normalize().toString()
        return forbiddenPrefixes.any { prefix ->
            normalized == prefix || normalized.startsWith("$prefix/")
        }
    }

    fun toDirectMediaPath(sharedPath: Path): String {
        val normalized = sharedPath.normalize()
        return if (normalized.startsWith(sharedRoot)) {
            val rel = sharedRoot.relativize(normalized).toString()
            if (rel.isEmpty()) "/data/media/0" else "/data/media/0/$rel"
        } else {
            normalized.toString()
        }
    }

    fun isMediaExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in MEDIA_EXTENSIONS
    }

    fun isImageExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    fun isVideoExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTENSIONS
    }

    fun hasNoMediaAncestor(root: Path, directory: Path): Path? {
        var current: Path? = directory.normalize()
        val stop = root.normalize()
        while (current != null && current.startsWith(stop)) {
            val marker = current.resolve(".nomedia")
            if (Files.exists(marker, NOFOLLOW_LINKS)) return marker
            if (current == stop) break
            current = current.parent
        }
        return null
    }

    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif", "bmp", "dng", "raw")
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v", "ts")
    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")
    val MEDIA_EXTENSIONS = IMAGE_EXTENSIONS + VIDEO_EXTENSIONS + AUDIO_EXTENSIONS
}
