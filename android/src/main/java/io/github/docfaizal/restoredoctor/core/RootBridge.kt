package io.github.docfaizal.restoredoctor.core

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Result of a single command executed through libsu (KernelSU / Magisk / APatch).
 */
data class ShellResult(
    val exitCode: Int,
    val stdout: List<String>,
    val stderr: List<String>,
) {
    val isSuccess: Boolean get() = exitCode == 0
    val outText: String get() = stdout.joinToString("\n")
    val errText: String get() = stderr.joinToString("\n")
}

data class RootStatus(
    val available: Boolean,
    val managerHint: String,
    val uid: Int?,
    val kernelVersion: String,
) {
    val label: String
        get() = if (available) "Root ($managerHint · UID ${uid ?: 0})" else "Non-root mode"
}

/**
 * Thin, safe wrapper around topjohnwu/libsu.
 * Compatible with KernelSU, KernelSU-Next, SukiSU, Magisk, and APatch.
 * Never remounts system partitions or drops page cache.
 */
object RootBridge {
    @Volatile
    private var configured = false

    @Synchronized
    fun ensureConfigured() {
        if (configured) return
        Shell.enableVerboseLogging = false
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(25)
        )
        configured = true
    }

    suspend fun checkRoot(): RootStatus = withContext(Dispatchers.IO) {
        ensureConfigured()
        val isRoot = runCatching { Shell.getShell().isRoot }.getOrDefault(false)
        if (!isRoot) {
            return@withContext RootStatus(
                available = false,
                managerHint = "Not granted",
                uid = null,
                kernelVersion = System.getProperty("os.version") ?: "unknown",
            )
        }
        val uid = exec("id -u").stdout.firstOrNull()?.trim()?.toIntOrNull()
        val hint = detectManager()
        val kernel = exec("uname -r").stdout.firstOrNull()?.trim().orEmpty()
        RootStatus(
            available = uid == 0,
            managerHint = hint,
            uid = uid,
            kernelVersion = kernel,
        )
    }

    private fun detectManager(): String {
        val probe = exec(
            """
            if [ -n "${'$'}KSU" ] || [ -e /data/adb/ksu ] || [ -e /data/adb/ksud ]; then
              echo "KernelSU"
            elif [ -e /data/adb/ap ]; then
              echo "APatch"
            elif command -v magisk >/dev/null 2>&1 || [ -e /data/adb/magisk ]; then
              echo "Magisk"
            else
              echo "su"
            fi
            """.trimIndent()
        )
        return probe.stdout.firstOrNull()?.trim().takeUnless { it.isNullOrBlank() } ?: "su"
    }

    fun isRootGranted(): Boolean {
        ensureConfigured()
        return runCatching { Shell.isAppGrantedRoot() == true || Shell.getShell().isRoot }.getOrDefault(false)
    }

    fun exec(command: String): ShellResult {
        ensureConfigured()
        val res = runCatching { Shell.cmd(command).exec() }.getOrElse { ex ->
            return ShellResult(-1, emptyList(), listOf(ex.message ?: "Shell execution failed"))
        }
        return ShellResult(res.code, res.out, res.err)
    }

    suspend fun execAsync(command: String): ShellResult = withContext(Dispatchers.IO) {
        exec(command)
    }

    /**
     * Strictly POSIX single-quote escapes a string for safe shell use.
     */
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
