package photosort.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DateSource(val label: String, val reliable: Boolean) {
    FILE_NAME("파일 이름", true),
    EXIF("촬영 정보(EXIF)", true),
    ADDED("기기에 추가된 시각", false),
    MODIFIED("파일 수정 시각", false),
    UNKNOWN("알 수 없음", false),
}

data class ResolvedDate(val instant: Instant?, val source: DateSource)

/**
 * Picks the best date for a file.
 *
 * Order: a date written in the file name, then EXIF (MediaStore DATE_TAKEN),
 * then when the file was added, then when it was modified. The last two
 * change when a file is copied, synced or re-downloaded, so they are marked
 * unreliable.
 */
class DateResolver(
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Instant = Instant::now,
) {
    fun resolve(info: MediaInfo): ResolvedDate {
        fromFileName(info.displayName)?.let { return ResolvedDate(it, DateSource.FILE_NAME) }
        info.dateTakenMs?.let(::plausible)?.let { return ResolvedDate(it, DateSource.EXIF) }
        info.dateAddedMs?.let(::plausible)?.let { return ResolvedDate(it, DateSource.ADDED) }
        info.dateModifiedMs?.let(::plausible)?.let { return ResolvedDate(it, DateSource.MODIFIED) }
        return ResolvedDate(null, DateSource.UNKNOWN)
    }

    /** Reads a date from names like `20260905_154143.jpg`, `Screenshot_20260820_223726_NIKKE.jpg` or `1787473893828.jpg`. */
    fun fromFileName(name: String): Instant? {
        val stem = name.substringBeforeLast('.')
        DATE_TIME.find(stem)?.let { m ->
            val text = m.groupValues[1] + m.groupValues[2]
            val local = runCatching { LocalDateTime.parse(text, FORMAT) }.getOrNull()
            local?.atZone(zone)?.toInstant()?.let(::plausible)?.let { return it }
        }
        EPOCH_MS.find(stem)?.let { m ->
            m.groupValues[1].toLongOrNull()?.let { ms -> plausible(Instant.ofEpochMilli(ms))?.let { return it } }
        }
        return null
    }

    private fun plausible(ms: Long): Instant? = plausible(Instant.ofEpochMilli(ms))

    private fun plausible(instant: Instant): Instant? {
        val min = Instant.parse("2000-01-01T00:00:00Z")
        val max = now().plusSeconds(86_400)
        return instant.takeIf { it >= min && it <= max }
    }

    private companion object {
        // yyyyMMdd, then _ or -, then HHmmss; not part of a longer run of digits.
        val DATE_TIME = Regex("""(?<!\d)((?:19|20)\d{6})[_-](\d{6})(?!\d)""")
        // 13-digit epoch milliseconds, standing alone or after an underscore.
        val EPOCH_MS = Regex("""(?:^|_)(1\d{12})(?!\d)""")
        val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    }
}
