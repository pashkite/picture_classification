package photosort.core

/**
 * What the app knows about one gallery file, read from MediaStore.
 * Times are epoch milliseconds; null when MediaStore has no value.
 */
data class MediaInfo(
    val id: Long,
    val displayName: String,
    val relativePath: String,
    val mimeType: String,
    val dateTakenMs: Long?,
    val dateAddedMs: Long?,
    val dateModifiedMs: Long?,
    val sizeBytes: Long? = null,
)

/** Top-level categories. Order here is display order. */
enum class Category(val label: String) {
    PEOPLE("인물"),
    PLACE("풍경·장소"),
    FOOD("음식"),
    DOCUMENT("문서·스캔"),
    GAME_SCREENSHOT("게임 스크린샷"),
    APP_SCREENSHOT("앱 스크린샷"),
    ILLUSTRATION("일러스트·짤·저장 이미지"),
    AI_GENERATED("AI 생성 이미지"),
    VIDEO("동영상"),
    UNSORTED("미분류"),
}

/** Where a classification came from. */
enum class Basis {
    /** Decided from the file's name, folder or type. */
    METADATA,
    /** Decided by the image model (not yet implemented). */
    MODEL,
    /** Set by the user. */
    USER,
    /** Nothing decided it. */
    NONE,
}

data class Classification(
    val category: Category,
    /** Second level, e.g. the app or game a screenshot was taken in. */
    val subcategory: String?,
    val basis: Basis,
)
