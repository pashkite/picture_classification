package photosort.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DateResolverTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val resolver = DateResolver(seoul) { Instant.parse("2026-12-06T00:00:00Z") }

    private fun info(name: String, taken: Long? = null, added: Long? = null, modified: Long? = null) =
        MediaInfo(1, name, "DCIM/Camera/", "image/jpeg", taken, added, modified)

    @Test
    fun cameraFileName() {
        val d = resolver.resolve(info("20260905_154143.jpg"))
        assertEquals(DateSource.FILE_NAME, d.source)
        assertEquals(Instant.parse("2026-09-05T06:41:43Z"), d.instant)
    }

    @Test
    fun cameraFileNameWithCopySuffix() {
        assertEquals(Instant.parse("2026-08-09T02:49:05Z"), resolver.fromFileName("20260809_114905(0).jpg"))
    }

    @Test
    fun screenshotAndScanAndRecordingNames() {
        assertEquals(Instant.parse("2026-08-20T13:37:26Z"), resolver.fromFileName("Screenshot_20260820_223726_NIKKE.jpg"))
        assertEquals(Instant.parse("2026-12-06T05:14:15Z"), resolver.fromFileName("Scan_20261206_141415.jpg"))
        assertEquals(Instant.parse("2026-12-06T11:43:59Z"), resolver.fromFileName("Screen_Recording_20261206_204359.mp4"))
    }

    @Test
    fun epochMillisName() {
        assertEquals(Instant.ofEpochMilli(1787473893828), resolver.fromFileName("1787473893828.jpg"))
        assertEquals(Instant.ofEpochMilli(1793441113754), resolver.fromFileName("대구광역시-2025-08-15 (10)_1793441113754.jpg"))
    }

    @Test
    fun hashNamesHaveNoDate() {
        assertNull(resolver.fromFileName("05e0841b932246f478b447d97db9640525af2ad79bcab5385df37631d2bf6780.jpg"))
        assertNull(resolver.fromFileName("file_00000000bedc823088dc39d7909ab6b5.png"))
        assertNull(resolver.fromFileName("6f2d5014-f748-4989-8f0f-5084a05ce67f.jpeg"))
    }

    @Test
    fun fallsBackToExifThenAddedThenModified() {
        val exif = 1_780_000_000_000
        val added = 1_790_000_000_000
        val modified = 1_795_000_000_000
        assertEquals(ResolvedDate(Instant.ofEpochMilli(exif), DateSource.EXIF), resolver.resolve(info("a.jpg", exif, added, modified)))
        assertEquals(ResolvedDate(Instant.ofEpochMilli(added), DateSource.ADDED), resolver.resolve(info("a.jpg", null, added, modified)))
        assertEquals(ResolvedDate(Instant.ofEpochMilli(modified), DateSource.MODIFIED), resolver.resolve(info("a.jpg", null, null, modified)))
        assertEquals(ResolvedDate(null, DateSource.UNKNOWN), resolver.resolve(info("a.jpg")))
    }

    @Test
    fun fileNameWinsOverExif() {
        val d = resolver.resolve(info("20260905_154143.jpg", taken = 1_700_000_000_000))
        assertEquals(DateSource.FILE_NAME, d.source)
    }

    @Test
    fun ignoresImplausibleDates() {
        assertNull(resolver.fromFileName("Screenshot_20991231_000000_X.jpg"))
        assertEquals(DateSource.ADDED, resolver.resolve(info("a.jpg", taken = 0, added = 1_790_000_000_000)).source)
    }
}

class DateResolverDayTest {
    private val resolver = DateResolver(ZoneId.of("Asia/Seoul")) { Instant.parse("2026-12-06T00:00:00Z") }

    @Test
    fun dayOnlyNamesComeAfterExif() {
        val noExif = MediaInfo(1, "위치 없음-2026-08-15 (3).png", "", "image/png", null, 1_790_000_000_000, null)
        assertEquals(ResolvedDate(Instant.parse("2026-08-15T03:00:00Z"), DateSource.FILE_NAME_DAY), resolver.resolve(noExif))
        val withExif = noExif.copy(dateTakenMs = 1_780_000_000_000)
        assertEquals(DateSource.EXIF, resolver.resolve(withExif).source)
        assertNull(resolver.dayFromFileName("2026-13-45.jpg"))
    }
}
