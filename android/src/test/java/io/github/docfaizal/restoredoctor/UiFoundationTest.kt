package io.github.docfaizal.restoredoctor

import io.github.docfaizal.restoredoctor.core.OpLog
import io.github.docfaizal.restoredoctor.core.RootStatus
import io.github.docfaizal.restoredoctor.core.ShellResult
import io.github.docfaizal.restoredoctor.ui.NoticeLevel
import io.github.docfaizal.restoredoctor.ui.describeError
import io.github.docfaizal.restoredoctor.ui.levelForSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ShellResultTest {
    @Test
    fun successHasNoFailureReason() {
        val ok = ShellResult(0, listOf("0"), emptyList())
        assertTrue(ok.isSuccess)
        assertFalse(ok.didNotFinish)
        assertEquals("", ok.failureReason())
    }

    @Test
    fun explainsStderrWithExitCode() {
        val denied = ShellResult(1, emptyList(), listOf("chown: '/data/media/0/x': Operation not permitted", ""))
        assertEquals("exit 1 · chown: '/data/media/0/x': Operation not permitted", denied.failureReason())
    }

    @Test
    fun fallsBackToStdoutWhenStderrIsEmpty() {
        val failed = ShellResult(2, listOf("Package not found"), emptyList())
        assertEquals("exit 2 · Package not found", failed.failureReason())
    }

    @Test
    fun namesCommonExitCodesInPlainLanguage() {
        assertEquals("tool not found on this ROM", ShellResult(127, emptyList(), emptyList()).failureReason())
        assertEquals("permission denied", ShellResult(126, emptyList(), emptyList()).failureReason())
        assertEquals("timed out", ShellResult(124, emptyList(), emptyList()).failureReason())
        assertEquals("exit code 7", ShellResult(7, emptyList(), emptyList()).failureReason())
    }

    @Test
    fun detectsAJobThatNeverFinished() {
        val cutOff = ShellResult(-1, emptyList(), emptyList())
        assertTrue(cutOff.didNotFinish)
        assertTrue(cutOff.failureReason().startsWith("command did not finish"))
    }

    @Test
    fun rootStatusLabelIsHonestAboutBothStates() {
        val rooted = RootStatus(available = true, managerHint = "KernelSU", uid = 0, kernelVersion = "6.6.56")
        assertEquals("Root · KernelSU", rooted.label)
        assertEquals("UID 0 · kernel 6.6.56", rooted.detail)

        val denied = RootStatus(available = false, managerHint = "Denied by the root manager", uid = null, kernelVersion = "")
        assertEquals("No root", denied.label)
        assertEquals("Denied by the root manager", denied.detail)
    }
}

class UiStateTest {
    @Test
    fun summaryWithFailedItemsIsAWarningNotASuccess() {
        assertEquals(NoticeLevel.WARN, levelForSummary("Ownership repair done: 2 fixed, 3 failed (restorecon applied)."))
        assertEquals(NoticeLevel.WARN, levelForSummary("Updated timestamps: 10 succeeded, 1 failed (MediaStore rescanned)."))
    }

    @Test
    fun summaryWithNoFailuresIsOk() {
        assertEquals(NoticeLevel.OK, levelForSummary("Ownership repair done: 5 fixed, 0 failed (restorecon applied)."))
        assertEquals(NoticeLevel.OK, levelForSummary("Scanned 64/64 files · 64 returned valid MediaStore URIs."))
    }

    @Test
    fun describeErrorKeepsTheCauseChain() {
        val inner = IllegalStateException("Target already exists: .nomedia")
        val outer = RuntimeException("Repair failed", inner)
        val text = describeError(outer)
        assertTrue(text.startsWith("RuntimeException: Repair failed"))
        assertTrue(text.contains("Caused by IllegalStateException: Target already exists: .nomedia"))
    }
}

class OpLogTest {
    @Before
    fun reset() {
        OpLog.clear()
    }

    @Test
    fun newestEntryComesFirstAndRenderIsOldestFirst() {
        OpLog.log("shell", "first")
        OpLog.log("media", "second")
        assertEquals(listOf("second", "first"), OpLog.entries.map { it.message })
        val rendered = OpLog.render()
        assertTrue(rendered.indexOf("first") < rendered.indexOf("second"))
        assertTrue(rendered.contains("[media] second"))
    }

    @Test
    fun collapsesScriptsToOneLineAndCapsLength() {
        val script = "if [ -d /data/media/0/Android/data ]; then\n  stat -c '%n|%u|%g|%a' \"\$d\"\nfi"
        assertEquals("if [ -d /data/media/0/Android/data ]; then stat -c '%n|%u|%g|%a' \"\$d\" fi", OpLog.oneLine(script))
        assertEquals(301, OpLog.oneLine("x".repeat(1000)).length)
        assertTrue(OpLog.oneLine("x".repeat(1000)).endsWith("…"))
    }

    @Test
    fun ignoresBlankMessages() {
        OpLog.log("shell", "   ")
        assertTrue(OpLog.entries.isEmpty())
    }
}
