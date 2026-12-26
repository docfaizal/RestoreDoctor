package io.github.docfaizal.restoredoctor

import io.github.docfaizal.restoredoctor.engines.TimestampParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TimestampParserTest {
    @Test
    fun parsesCompactCameraFilename() {
        val epoch = TimestampParser.parseFromFilename("IMG_20250814_193045.jpg", ZoneOffset.UTC)
        val expected = LocalDateTime.of(2025, 8, 14, 19, 30, 45).toEpochSecond(ZoneOffset.UTC)
        assertEquals(expected, epoch)
    }

    @Test
    fun parsesPixelAndScreenshotFilenames() {
        assertNotNull(TimestampParser.parseFromFilename("PXL_20241201_080512345.mp4", ZoneOffset.UTC))
        assertNotNull(TimestampParser.parseFromFilename("Screenshot_2026-01-15-10-20-30.png", ZoneOffset.UTC))
    }

    @Test
    fun parsesWhatsAppDateFilename() {
        val epoch = TimestampParser.parseFromFilename("IMG-20240520-WA0012.jpg", ZoneOffset.UTC)
        val expected = LocalDateTime.of(2024, 5, 20, 12, 0, 0).toEpochSecond(ZoneOffset.UTC)
        assertEquals(expected, epoch)
    }

    @Test
    fun rejectsZeroExifAndRandomNames() {
        assertNull(TimestampParser.parseExifDate("0000:00:00 00:00:00", ZoneOffset.UTC))
        assertNull(TimestampParser.parseFromFilename("vacation_photo.jpg", ZoneOffset.UTC))
    }
}
