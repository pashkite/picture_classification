package photosort.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MetadataClassifierTest {
    private val classifier = MetadataClassifier()

    private fun classify(name: String, mime: String = "image/jpeg", path: String = "DCIM/Camera/") =
        classifier.classify(MediaInfo(1, name, path, mime, null, null, null))

    @Test
    fun gameScreenshots() {
        assertEquals(
            Classification(Category.GAME_SCREENSHOT, "NIKKE", Basis.METADATA),
            classify("Screenshot_20260820_223726_NIKKE.jpg", path = "DCIM/Screenshots/"),
        )
        assertEquals(Category.GAME_SCREENSHOT, classify("Screenshot_20260904_193829_Trickcal Revive.jpg").category)
        assertEquals("Trickcal Revive", classify("Screenshot_20260904_193829_Trickcal Revive.jpg").subcategory)
    }

    @Test
    fun appScreenshots() {
        assertEquals(
            Classification(Category.APP_SCREENSHOT, "Samsung Health", Basis.METADATA),
            classify("Screenshot_20260903_205731_Samsung Health.jpg"),
        )
        assertEquals("One UI Home", classify("Screenshot_20260824_142037_One UI Home.jpg").subcategory)
    }

    @Test
    fun screenshotWithoutAppName() {
        val c = classify("Screenshot_20261101_120007.jpg")
        assertEquals(Category.APP_SCREENSHOT, c.category)
        assertNull(c.subcategory)
    }

    @Test
    fun screenshotFolderCounts() {
        assertEquals(Category.APP_SCREENSHOT, classify("abc.png", path = "Pictures/Screenshots/").category)
    }

    @Test
    fun userGameList() {
        val custom = MetadataClassifier(gameApps = setOf("samsung health"))
        val c = custom.classify(MediaInfo(1, "Screenshot_20260903_205731_Samsung Health.jpg", "", "image/jpeg", null, null, null))
        assertEquals(Category.GAME_SCREENSHOT, c.category)
    }

    @Test
    fun videosAndRecordings() {
        assertEquals(Classification(Category.VIDEO, null, Basis.METADATA), classify("20260820_183357.mp4", "video/mp4"))
        assertEquals("화면 녹화", classify("Screen_Recording_20261206_204359.mp4", "video/mp4").subcategory)
    }

    @Test
    fun scans() {
        assertEquals(Classification(Category.DOCUMENT, "스캔", Basis.METADATA), classify("Scan_20261206_141415.jpg"))
    }

    @Test
    fun cameraAndSavedImagesAreLeftForTheModel() {
        for (name in listOf("20260905_154143.jpg", "1787473893828.jpg", "05e0841b932246f4.jpg", "20260823_173214.gif")) {
            assertEquals(Classification(Category.UNSORTED, null, Basis.NONE), classify(name, if (name.endsWith(".gif")) "image/gif" else "image/jpeg"))
        }
    }
}

class GameListTest {
    @Test
    fun gamesFromPhoneLog() {
        val c = MetadataClassifier()
        for (app in listOf("Endfield", "HonkaiStarRail", "Master Duel", "Pokmon GO", "Pokmon Champions", "Chaos Zero Nightmare", "TFT")) {
            val info = MediaInfo(1, "Screenshot_20260820_223726_$app.jpg", "DCIM/Screenshots/", "image/jpeg", null, null, null)
            assertEquals(Category.GAME_SCREENSHOT, c.classify(info).category, app)
        }
    }
}
