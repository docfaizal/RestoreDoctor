package io.github.docfaizal.restoredoctor

import io.github.docfaizal.restoredoctor.engines.CleanupRules
import io.github.docfaizal.restoredoctor.engines.MediaHeaderSniffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupRulesTest {
    @Test
    fun classifiesStagingAndTempNames() {
        assertTrue(CleanupRules.isStagingDirName(".fenrir-Ab12Cd34"))
        assertFalse(CleanupRules.isStagingDirName("normal-folder"))
        assertTrue(CleanupRules.isTempFileName("backup.tmp"))
        assertTrue(CleanupRules.isTempFileName("photo.jpg.partial"))
        assertFalse(CleanupRules.isTempFileName("IMG_001.jpg"))
    }

    @Test
    fun detectsLikelyPackageFolders() {
        assertTrue(CleanupRules.isLikelyPackageFolder("com.whatsapp"))
        assertTrue(CleanupRules.isLikelyPackageFolder("org.telegram.messenger"))
        assertFalse(CleanupRules.isLikelyPackageFolder(".nomedia"))
        assertFalse(CleanupRules.isLikelyPackageFolder("Cache"))
    }

    @Test
    fun sniffsWebpDisguisedAsJpg() {
        val webp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0, 0, 0, 0,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
        )
        val detected = MediaHeaderSniffer.detectFormat(webp, webp.size)
        assertEquals("webp", detected)
        assertTrue(MediaHeaderSniffer.isExtensionMismatch("photo.jpg", detected))
        assertFalse(MediaHeaderSniffer.isExtensionMismatch("photo.webp", detected))
    }
}
