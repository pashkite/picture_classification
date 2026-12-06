package photosort.core

/**
 * A plain-text summary of a gallery scan, for the user to share when
 * something is misclassified. It holds counts and masked file-name patterns,
 * not file names: digits become `#`, long hex runs become `<hex>`, and a
 * pattern seen only once is counted but not written out.
 */
object ScanReport {

    data class Entry(
        val info: MediaInfo,
        val classification: Classification,
        val date: ResolvedDate,
        /** Copies folded into this entry (1 = no duplicates). */
        val copies: Int = 1,
        val prediction: Prediction? = null,
        val label: Category? = null,
    )

    fun build(entries: List<Entry>, header: Map<String, String> = emptyMap(), evaluation: Evaluation? = null): String = buildString {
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

        section(
            "category by folder",
            entries.groupingBy { "${maskFolder(it.info.relativePath)} / ${it.classification.category.name}" }.eachCount(),
        )

        duplicateSection(entries)
        modelSection(entries, evaluation)

        val unsorted = entries.filter { it.classification.category == Category.UNSORTED }
        patternSection("UNSORTED name patterns", unsorted.map { maskName(it.info.displayName) })
        patternSection(
            "UNSORTED folder | name pattern",
            unsorted.map { "${maskFolder(it.info.relativePath, depth = 2)} | ${maskName(it.info.displayName)}" },
        )
        patternSection("all name patterns", entries.map { maskName(it.info.displayName) })
    }

    private fun bucket(v: Float, step: Float = 0.1f): String {
        val lo = (kotlin.math.floor(v / step) * step).coerceIn(0f, 1f - step)
        return "%.2f-%.2f".format(lo, lo + step)
    }

    private fun StringBuilder.modelSection(entries: List<Entry>, evaluation: Evaluation?) {
        appendLine("## shown items (duplicates folded)")
        appendLine("items: ${entries.size}, folded copies: ${entries.sumOf { it.copies - 1 }}")
        appendLine()
        section("basis", entries.groupingBy { it.classification.basis.name }.eachCount())
        val predicted = entries.mapNotNull { e -> e.prediction?.let { e to it } }
        appendLine("## model")
        appendLine("with embedding: ${predicted.size}")
        appendLine("user labels: ${entries.count { it.label != null }}")
        appendLine()
        section("model result (source / category)", predicted.groupingBy { (_, p) -> "${p.source.name} / ${p.category.name}" }.eachCount())
        section("model guess when unsorted", predicted.filter { it.second.category == Category.UNSORTED }.groupingBy { it.second.guess.name }.eachCount())
        section("prompt confidence (guess / bucket)", predicted.filter { it.second.source == Prediction.Source.PROMPTS }
            .groupingBy { (_, p) -> "${p.guess.name} / ${bucket(p.confidence)}" }.eachCount())
        section("nearest example similarity", predicted.mapNotNull { it.second.nearestExample }.groupingBy { bucket(it) }.eachCount())
        section("user label / model category", entries.filter { it.label != null && it.prediction != null }
            .groupingBy { "${it.label!!.name} / ${it.prediction!!.category.name}" }.eachCount())
        if (evaluation != null) {
            appendLine("## evaluation (leave-one-out on user labels)")
            appendLine("labeled: ${evaluation.labeled}")
            appendLine("example weights: alpha=${evaluation.weights.alpha}, beta=${evaluation.weights.beta}")
            appendLine("prompts only, best guess correct: ${evaluation.promptCorrect}")
            appendLine("with examples, best guess correct: ${evaluation.combinedCorrect}")
            appendLine("with examples, sorted (confident): ${evaluation.combinedSorted}")
            evaluation.confusion.forEach { (label, row) ->
                appendLine("${label.name} -> " + row.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key.name} ${it.value}" })
            }
            appendLine()
        }
    }

    /** `Screenshot_20260820_223726_NIKKE.jpg` → `Screenshot_########_######_NIKKE.jpg`. */
    fun maskName(name: String): String =
        name.replace(HEX_RUN, "<hex>")
            .replace(UUID, "<uuid>")
            .replace(DIGIT, "#")

    /**
     * Folder paths can hold personal names below the top two levels, so only
     * those are kept. The previous app's folders are kept one level deeper
     * because that level is its category name.
     */
    fun maskFolder(path: String, depth: Int = 2): String {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "(none)"
        val keep = if (parts.getOrNull(1) == OLD_APP_FOLDER) maxOf(depth, 3) else depth
        val kept = parts.take(keep).joinToString("/")
        return if (parts.size > keep) "$kept/…" else kept
    }

    /**
     * Files with the same size and EXIF time are counted as copies of one
     * photo. Reports how many there are and which folders the copies sit in.
     */
    private fun StringBuilder.duplicateSection(entries: List<Entry>) {
        val groups = entries
            .filter { it.info.sizeBytes != null && it.info.dateTakenMs != null }
            .groupBy { it.info.sizeBytes to it.info.dateTakenMs }
            .values.filter { it.size > 1 }
        appendLine("## duplicates (same size + EXIF time)")
        appendLine("files with size+EXIF: ${entries.count { it.info.sizeBytes != null && it.info.dateTakenMs != null }}")
        appendLine("duplicate groups: ${groups.size}")
        appendLine("extra copies: ${groups.sumOf { it.size - 1 }}")
        appendLine()
        section(
            "duplicate group folders",
            groups.groupingBy { g -> g.map { maskFolder(it.info.relativePath, depth = 2) }.sorted().joinToString(" + ") }.eachCount(),
        )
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

    private const val OLD_APP_FOLDER = "PersonalMediaSorter"
    private val HEX_RUN = Regex("""(?i)(?<![0-9a-z])[0-9a-f]{16,}(?![0-9a-z])""")
    private val UUID = Regex("""(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}""")
    private val DIGIT = Regex("""\d""")
}
