package io.github.docfaizal.restoredoctor

import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class StorageScopeTest {
    @Test
    fun validatesRelativePaths() {
        assertTrue(StorageScope.isValidRelativeInput("DCIM/Camera"))
        assertTrue(StorageScope.isValidRelativeInput("Pictures"))
        assertFalse(StorageScope.isValidRelativeInput("../etc/passwd"))
        assertFalse(StorageScope.isValidRelativeInput("/system/app"))
        assertFalse(StorageScope.isValidRelativeInput("DCIM/../../secret"))
        assertFalse(StorageScope.isValidRelativeInput("DCIM/\u0000bad"))
    }

    @Test
    fun protectsSystemPartitions() {
        assertTrue(StorageScope.isForbiddenSystemPath("/system/build.prop"))
        assertTrue(StorageScope.isForbiddenSystemPath("/vendor"))
        assertTrue(StorageScope.isForbiddenSystemPath("/dev/block/by-name/boot"))
        assertFalse(StorageScope.isForbiddenSystemPath("/data/media/0/DCIM/Camera"))
    }

    @Test
    fun flagsAndroidRestrictedPaths() {
        assertTrue(StorageScope.isAndroidRestricted(Path.of("/data/media/0/Android/data/com.foo")))
        assertTrue(StorageScope.isAndroidRestricted(Path.of("/data/media/0/Android/obb/com.bar")))
        assertFalse(StorageScope.isAndroidRestricted(Path.of("/data/media/0/Android/media/com.whatsapp")))
    }

    @Test
    fun posixQuotesSingleQuotesSafely() {
        assertEquals("'it'\\''s a test'", RootBridge.quote("it's a test"))
    }
}
