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

    /** True when the command could not start or was cut off (timeout, dead shell). */
    val didNotFinish: Boolean get() = exitCode == RootBridge.EXIT_NOT_EXECUTED

    /** Short, user-facing explanation of why the command did not succeed. Empty on success. */
    fun failureReason(): String {
        if (isSuccess) return ""
        val err = stderr.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ").take(300)
        if (err.isNotEmpty()) return "exit $exitCode · $err"
        val out = stdout.lastOrNull { it.isNotBlank() }?.trim().orEmpty().take(200)
        if (out.isNotEmpty()) return "exit $exitCode · $out"
        val plain = when {
            didNotFinish -> "command did not finish (timed out or the root shell closed)"
            exitCode == 124 || exitCode == 137 -> "timed out"
            exitCode == 126 -> "permission denied"
            exitCode == 127 -> "tool not found on this ROM"
            else -> "exit code $exitCode"
        }
        return plain
    }
}

data class RootStatus(
    val available: Boolean,
    val managerHint: String,
    val uid: Int?,
    val kernelVersion: String,
) {
    val label: String
        get() = if (available) "Root · $managerHint" else "No root"

    /** Second line shown under the root chip. */
    val detail: String
        get() = if (available) {
            "UID ${uid ?: 0}" + if (kernelVersion.isNotBlank()) " · kernel $kernelVersion" else ""
        } else {
            managerHint
        }
}

/**
 * Thin, safe wrapper around topjohnwu/libsu.
 * Compatible with KernelSU, KernelSU-Next, SukiSU, Magisk, and APatch.
 * Never remounts system partitions and never drops page cache.
 */
object RootBridge {
    private const val TAG = "Root"

    /** Ordinary commands must finish within this many seconds. */
    const val SHORT_TIMEOUT_SEC = 25L

    /** Minute-long jobs (ART optimization, big recursive repairs) get their own shell with this limit. */
    const val LONG_TIMEOUT_SEC = 900L

    /** libsu's code for a job that never ran or was cut off. */
    const val EXIT_NOT_EXECUTED = -1

    @Volatile
    private var configured = false

    private val lock = Any()
    private var shortShell: Shell? = null
    private var longShell: Shell? = null

    @Synchronized
    fun ensureConfigured() {
        if (configured) return
        Shell.enableVerboseLogging = false
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(SHORT_TIMEOUT_SEC)
        )
        configured = true
    }

    /**
     * Closes the cached shells so the next check asks the root manager again.
     * libsu keeps one main shell for the life of the process; if root was refused (or the
     * prompt timed out) when it was created, every later check would keep saying "no root".
     */
    fun resetRootSession() {
        val stale = synchronized(lock) {
            val shells = listOfNotNull(shortShell, longShell)
            shortShell = null
            longShell = null
            shells
        }
        stale.forEach { runCatching { it.close() } }
        OpLog.log(TAG, "Root session reset; the next check asks the manager again.")
    }

    private fun reuse(existing: Shell?, create: () -> Shell): Shell =
        existing?.takeIf { it.isAlive } ?: create()

    private fun shellShort(): Shell = synchronized(lock) {
        reuse(shortShell) { Shell.getShell() }.also { shortShell = it }
    }

    private fun shellLong(): Shell = synchronized(lock) {
        reuse(longShell) {
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(LONG_TIMEOUT_SEC)
                .build()
        }.also { longShell = it }
    }

    private fun cachedShort(): Shell? = synchronized(lock) { shortShell }

    /**
     * Checks root. With [retry] the cached shells are closed first, so the manager is asked again.
     * Without [retry] a stale non-root shell is still refreshed if the manager already allows us.
     */
    suspend fun checkRoot(retry: Boolean = false): RootStatus = withContext(Dispatchers.IO) {
        ensureConfigured()
        if (retry) {
            resetRootSession()
        } else if (Shell.isAppGrantedRoot() == true) {
            val cached = cachedShort()
            if (cached != null && cached.isAlive && !cached.isRoot) resetRootSession()
        }

        val granted = runCatching { shellShort().isRoot }.getOrElse { ex ->
            OpLog.log(TAG, "Root check failed: ${ex.javaClass.simpleName}: ${ex.message}")
            false
        }
        if (!granted) {
            val denied = runCatching { Shell.isAppGrantedRoot() == false }.getOrDefault(false)
            return@withContext RootStatus(
                available = false,
                managerHint = if (denied) "Denied by the root manager" else "Not granted yet",
                uid = null,
                kernelVersion = runCatching { System.getProperty("os.version") }.getOrNull().orEmpty(),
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
        return runCatching { Shell.isAppGrantedRoot() == true || shellShort().isRoot }.getOrDefault(false)
    }

    /**
     * Runs a command. [longRunning] switches to a shell with a 15-minute limit
     * for jobs that legitimately take longer than [SHORT_TIMEOUT_SEC].
     * Must not be called from the main thread.
     */
    fun exec(command: String, longRunning: Boolean = false): ShellResult {
        ensureConfigured()
        val started = System.currentTimeMillis()
        val result = runCatching {
            val shell = if (longRunning) shellLong() else shellShort()
            shell.newJob().add(command).exec()
        }.getOrElse { ex ->
            return record(command, ShellResult(EXIT_NOT_EXECUTED, emptyList(), listOf("${ex.javaClass.simpleName}: ${ex.message}")), started)
        }
        return record(
            command,
            ShellResult(result.code, result.out, result.err),
            started,
        )
    }

    suspend fun execAsync(command: String, longRunning: Boolean = false): ShellResult =
        withContext(Dispatchers.IO) { exec(command, longRunning) }

    private fun record(command: String, result: ShellResult, started: Long): ShellResult {
        val elapsed = System.currentTimeMillis() - started
        val tail = if (result.isSuccess) {
            ""
        } else {
            "\n    ${result.failureReason()}"
        }
        OpLog.log(
            "shell",
            "exit ${result.exitCode} · ${elapsed} ms\n    $ ${OpLog.oneLine(command)}$tail",
        )
        return result
    }

    /**
     * Strictly POSIX single-quote escapes a string for safe shell use.
     */
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
