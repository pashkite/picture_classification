package photosort.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import photosort.core.DateResolver
import photosort.core.MetadataClassifier
import photosort.core.PromptBank
import java.io.File

class PhotoSortApp : Application() {
    val graph by lazy { AppGraph(this) }
}

val Context.graph: AppGraph get() = (applicationContext as PhotoSortApp).graph

/**
 * Progress of the background analysis. Shared by the worker (which writes
 * it) and the screen and notification (which show it).
 */
data class EmbeddingProgress(
    val done: Int,
    val total: Int,
    val decodeMs: Long?,
    val prepMs: Long?,
    val modelMs: Long?,
    val backend: String?,
    val running: Boolean,
) {
    val msPerImage: Long? get() = if (decodeMs != null && prepMs != null && modelMs != null) decodeMs + prepMs + modelMs else null
}

/** Things that live as long as the process: stores, prompts and progress. */
class AppGraph(context: Context) {
    val scanner = MediaScanner(context.contentResolver)
    val metadataClassifier = MetadataClassifier()
    val dates = DateResolver()
    val embeddings = EmbeddingStore(File(context.filesDir, "embeddings.bin")).also { it.load() }
    val labels = LabelStore(File(context.filesDir, "labels.tsv")).also { it.load() }
    val prompts: PromptBank by lazy { PromptBank.load() }

    internal val progressFlow = MutableStateFlow<EmbeddingProgress?>(null)
    val progress: StateFlow<EmbeddingProgress?> = progressFlow
    @Volatile var modelError: String? = null

    /** Reads the gallery and folds duplicates (same size and EXIF time) into one item. */
    fun scanLibrary(): List<GalleryItem> {
        val groups = scanner.scan().groupBy { info ->
            if (info.sizeBytes != null && info.dateTakenMs != null) "${info.sizeBytes}:${info.dateTakenMs}" else "id:${info.id}"
        }
        return groups.values.map { copies ->
            // Prefer a copy outside the previous app's folders.
            val keep = copies.firstOrNull { "PersonalMediaSorter" !in it.relativePath } ?: copies.first()
            GalleryItem(keep, metadataClassifier.classify(keep), dates.resolve(keep), copies.size)
        }.sortedByDescending { it.date.instant }
    }
}
