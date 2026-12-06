package photosort.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanReportTest {
    @Test
    fun masksNames() {
        assertEquals("Screenshot_########_######_NIKKE.jpg", ScanReport.maskName("Screenshot_20260820_223726_NIKKE.jpg"))
        assertEquals("<hex>.jpg", ScanReport.maskName("05e0841b932246f478b447d97db9640525af2ad79bcab5385df37631d2bf6780.jpg"))
        assertEquals("file_<hex>.png", ScanReport.maskName("file_00000000bedc823088dc39d7909ab6b5.png"))
        assertEquals("<uuid>.jpeg", ScanReport.maskName("6f2d5014-f748-4989-8f0f-5084a05ce67f.jpeg"))
        assertEquals("#############.jpg", ScanReport.maskName("1787473893828.jpg"))
    }

    @Test
    fun masksDeepFolders() {
        assertEquals("DCIM/Camera", ScanReport.maskFolder("DCIM/Camera/"))
        assertEquals("Pictures/KakaoTalk/…", ScanReport.maskFolder("Pictures/KakaoTalk/홍길동/"))
        assertEquals("(none)", ScanReport.maskFolder(""))
    }

    @Test
    fun reportListsRepeatedPatternsButNotUniqueNames() {
        val classifier = MetadataClassifier()
        val names = listOf(
            "Screenshot_20260820_223726_NIKKE.jpg",
            "Screenshot_20260821_101010_NIKKE.jpg",
            "KakaoTalk_20260901_123456789.jpg",
            "KakaoTalk_20260902_223456789.jpg",
            "재직증명서.jpg",
        )
        val entries = names.mapIndexed { i, n ->
            val info = MediaInfo(i.toLong(), n, "DCIM/Camera/", "image/jpeg", null, null, null)
            ScanReport.Entry(info, classifier.classify(info), ResolvedDate(Instant.EPOCH, DateSource.FILE_NAME))
        }
        val text = ScanReport.build(entries, mapOf("app" to "test"))
        assertTrue("total: 5" in text)
        assertTrue("2\tGAME_SCREENSHOT / NIKKE" in text)
        assertTrue("2\tKakaoTalk_########_#########.jpg" in text)
        assertFalse("재직증명서" in text)
    }
}

class ScanReportV2Test {
    private val classifier = MetadataClassifier()

    private fun entry(id: Long, name: String, path: String, size: Long?, taken: Long?): ScanReport.Entry {
        val info = MediaInfo(id, name, path, "image/jpeg", taken, null, null, size)
        return ScanReport.Entry(info, classifier.classify(info), ResolvedDate(null, DateSource.UNKNOWN))
    }

    @Test
    fun keepsOldAppCategoryLevel() {
        assertEquals("Pictures/PersonalMediaSorter/사람/…", ScanReport.maskFolder("Pictures/PersonalMediaSorter/사람/셀카/"))
        assertEquals("Pictures/PersonalMediaSorter/사람", ScanReport.maskFolder("Pictures/PersonalMediaSorter/사람/"))
    }

    @Test
    fun countsDuplicates() {
        val text = ScanReport.build(
            listOf(
                entry(1, "20260905_154143.jpg", "DCIM/Camera/", 100, 5),
                entry(2, "Hwawon-2026-09-05 (1).jpg", "Pictures/PersonalMediaSorter/사람/", 100, 5),
                entry(3, "20260905_154144.jpg", "DCIM/Camera/", 200, 6),
            ),
        )
        assertTrue("duplicate groups: 1" in text)
        assertTrue("extra copies: 1" in text)
        assertTrue("1\tDCIM/Camera + Pictures/PersonalMediaSorter/사람" in text)
    }
}
