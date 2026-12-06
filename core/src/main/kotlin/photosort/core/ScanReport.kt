package photosort.core

/**
 * A plain-text summary of a gallery scan, for the user to share when
 * something is misclassified. It holds counts and masked file-name patterns,
 * not file names: digits become `#`, long hex runs become `<hex>`, and a
 * pattern seen only once is counted but not written out.
 */
object ScanReport {

    data class Entry(val info: MediaInfo, val classification: Classification, val date: ResolvedDate)

    fun build(entries: List<Entry>, header: Map<String, String> = emptyMap()): String = buildString {
        appendLine("# photosort scan log")
        header.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine("total: ${entries.size}")
        appendLine()

        section("category", entries.groupingBy { it.classification.category.name }.eachCount())
        section(
            "screenshot app (category / app)",
            entries.filter { it.classification.category == Category.GAME_SCREENSHOT || it.classification.category == Category.APP_SCREENSHOT }
                .groupingBy { "${it.classification.category.name} / ${it.classification.subcategory ?: "(none)"}" }
                .eachCount(),
        )
        section("subcategory (other)",
            entries.filter { it.classification.category != Category.GAME_SCREENSHOT && it.classification.category != Category.APP_SCREENSHOT && it.classification.subcategory != null }
                .groupingBy { "${it.classification.category.name} / ${it.classification.subcategory}" }
                .eachCount(),
        )
        section("mime type", entries.groupingBy { it.info.mimeType.ifEmpty { "(none)" } }.eachCount())
        section("folder (relative path)", entries.groupingBy { maskFolder(it.info.relativePath) }.eachCount())
        section("date source", entries.groupingBy { it.date.source.name }.eachCount())
        section(
            "date source by category",
            entries.groupingBy { "${it.classification.category.name} / ${it.date.source.name}" }.eachCount(),
        )
        section(
            "has EXIF date (DATE_TAKEN) by category",
            entries.groupingBy { "${it.classification.category.name} / ${if (it.info.dateTakenMs != null) "yes" else "no"}" }.eachCount(),
        )

        val unsorted = entries.filter { it.classification.category == Category.UNSORTED }
        patternSection("UNSORTED name patterns", unsorted.map { maskName(it.info.displayName) })
        patternSection("all name patterns", entries.map { maskName(it.info.displayName) })
    }

    /** `Screenshot_20260820_223726_NIKKE.jpg` → `Screenshot_########_######_NIKKE.jpg`. */
    fun maskName(name: String): String =
        name.replace(HEX_RUN, "<hex>")
            .replace(UUID, "<uuid>")
            .replace(DIGIT, "#")

    /** Folder paths can hold personal names below the top two levels, so only those are kept. */
    fun maskFolder(path: String): String {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "(none)"
        val kept = parts.take(2).joinToString("/")
        return if (parts.size > 2) "$kept/…" else kept
    }

    private fun StringBuilder.section(title: String, counts: Map<String, Int>) {
        appendLine("## $title")
        if (counts.isEmpty()) appendLine("(none)")
        counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .forEach { appendLine("${it.value}\t${it.key}") }
        appendLine()
    }

    private fun StringBuilder.patternSection(title: String, patterns: List<String>) {
        val counts = patterns.groupingBy { it }.eachCount()
        val repeated = counts.filterValues { it >= 2 }
        val singles = counts.count { it.value == 1 }
        section("$title (seen 2+ times)", repeated)
        appendLine("$title seen once: $singles (not listed)")
        appendLine()
    }

    private val HEX_RUN = Regex("""(?i)(?<![0-9a-z])[0-9a-f]{16,}(?![0-9a-z])""")
    private val UUID = Regex("""(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}""")
    private val DIGIT = Regex("""\d""")
}
