package photosort.core

/**
 * Classifies what can be known for certain from the file's name, folder and
 * type, without looking at the pixels. Anything it cannot decide is left as
 * [Category.UNSORTED] with [Basis.NONE] for the image model.
 *
 * [gameApps] holds the screenshot app names the user counts as games.
 */
class MetadataClassifier(
    private val gameApps: Set<String> = DEFAULT_GAME_APPS,
) {
    fun classify(info: MediaInfo): Classification {
        val name = info.displayName
        val path = info.relativePath.lowercase()

        if (info.mimeType.startsWith("video/")) {
            val sub = if (SCREEN_RECORDING.containsMatchIn(name)) "화면 녹화" else null
            return Classification(Category.VIDEO, sub, Basis.METADATA)
        }

        if (SCAN.containsMatchIn(name)) {
            return Classification(Category.DOCUMENT, "스캔", Basis.METADATA)
        }

        if (isScreenshot(name, path)) {
            val app = screenshotApp(name)
            val category = if (app != null && app.normalized() in gameAppsNormalized) {
                Category.GAME_SCREENSHOT
            } else {
                Category.APP_SCREENSHOT
            }
            return Classification(category, app, Basis.METADATA)
        }

        return Classification(Category.UNSORTED, null, Basis.NONE)
    }

    /** The app name a Samsung-style screenshot name ends with, e.g. `NIKKE` in `Screenshot_20260820_223726_NIKKE.jpg`. */
    fun screenshotApp(name: String): String? =
        SCREENSHOT_APP.find(name.substringBeforeLast('.'))
            ?.groupValues?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun isScreenshot(name: String, lowerPath: String): Boolean =
        name.startsWith("Screenshot", ignoreCase = true) || "screenshots" in lowerPath

    private val gameAppsNormalized = gameApps.map { it.normalized() }.toSet()

    private fun String.normalized() = lowercase().filter { it.isLetterOrDigit() }

    companion object {
        val DEFAULT_GAME_APPS = setOf(
            "NIKKE",
            "Trickcal Revive",
            "LimbusCompany",
            "Riichi City",
            "Endfield",
            "HonkaiStarRail",
            "Master Duel",
            // Samsung drops the é from screenshot names.
            "Pokmon GO",
            "Pokémon GO",
            "Pokmon Champions",
            "Pokémon Champions",
            "Chaos Zero Nightmare",
            "TFT",
        )
        private val SCREEN_RECORDING = Regex("""^Screen[_ ]?Recording""", RegexOption.IGNORE_CASE)
        private val SCAN = Regex("""^Scan_\d{8}""", RegexOption.IGNORE_CASE)
        // Screenshot_yyyyMMdd_HHmmss_<App>; the app part must contain a letter.
        private val SCREENSHOT_APP = Regex("""^Screenshot_\d{8}[_-]\d{6}_(.*\p{L}.*)$""", RegexOption.IGNORE_CASE)
    }
}
