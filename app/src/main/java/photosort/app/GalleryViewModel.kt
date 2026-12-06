package photosort.app

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import photosort.core.Basis
import photosort.core.Category
import photosort.core.Classification
import photosort.core.Evaluation
import photosort.core.ExampleTuning
import photosort.core.ExampleWeights
import photosort.core.ImageClassifier
import photosort.core.LabeledExample
import photosort.core.MediaInfo
import photosort.core.Prediction
import photosort.core.ResolvedDate
import photosort.core.ScanReport
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * One photo as shown: duplicates (same size and EXIF time) are folded into
 * the first copy, and [copies] says how many there are.
 */
data class GalleryItem(
    val info: MediaInfo,
    val metadata: Classification,
    val date: ResolvedDate,
    val copies: Int,
    val prediction: Prediction? = null,
    val label: Category? = null,
) {
    val month: YearMonth? = date.instant?.atZone(ZoneId.systemDefault())?.let(YearMonth::from)

    /** User label, then metadata, then the model; otherwise unsorted. */
    val classification: Classification
        get() = when {
            label != null -> Classification(label, metadata.subcategory, Basis.USER)
            metadata.basis == Basis.METADATA -> metadata
            prediction != null && prediction.category != Category.UNSORTED ->
                Classification(prediction.category, null, Basis.MODEL)
            else -> metadata
        }

    /** Only photos the file name could not place go through the model. */
    val needsModel: Boolean get() = metadata.basis != Basis.METADATA
}

sealed interface GalleryState {
    data object NeedsPermission : GalleryState
    data object Loading : GalleryState
    data class Ready(
        val items: List<GalleryItem>,
        val evaluation: Evaluation?,
    ) : GalleryState {
        val counts: Map<Category, Int> = items.groupingBy { it.classification.category }.eachCount()
    }
}

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph

    private val _state = MutableStateFlow<GalleryState>(GalleryState.NeedsPermission)
    val state: StateFlow<GalleryState> = _state

    /** Updated per photo by the worker; kept apart from [state] so the grid does not redraw each time. */
    val progress: StateFlow<EmbeddingProgress?> = graph.progress
    val modelError: String? get() = graph.modelError

    private var items: List<GalleryItem> = emptyList()
    private var evaluation: Evaluation? = null
    private val reclassifyLock = Mutex()
    private var loaded = false

    fun load() {
        if (loaded) return
        loaded = true
        _state.value = GalleryState.Loading
        viewModelScope.launch {
            items = withContext(Dispatchers.IO) { graph.scanLibrary() }
            reclassify()
            EmbeddingWorker.start(getApplication())
            var lastDone = 0
            graph.progress.collect { p ->
                if (p == null) return@collect
                // Re-sort every 25 photos and when the run ends, not on every photo.
                if (p.done - lastDone >= RECLASSIFY_EVERY || !p.running) {
                    lastDone = p.done
                    reclassify()
                }
            }
        }
    }

    /** Drops every stored embedding and analyzes the whole gallery again (labels are kept). */
    fun reanalyze() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                graph.embeddings.clear()
                graph.embeddings.save()
            }
            reclassify()
            EmbeddingWorker.start(getApplication(), restart = true)
        }
    }

    /** Sets or clears the user's category for a photo; it becomes an example for the others. */
    fun setLabel(item: GalleryItem, category: Category?) = setLabels(listOf(item.info.id), category)

    /** Same as [setLabel] for many photos at once (multi-select). */
    fun setLabels(ids: Collection<Long>, category: Category?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { graph.labels.setAll(ids, category) }
            reclassify()
        }
    }

    private suspend fun reclassify() = withContext(Dispatchers.Default) {
        reclassifyLock.withLock {
            val userLabels = graph.labels.all()
            val examples = items.mapNotNull { item ->
                val category = userLabels[item.info.id] ?: return@mapNotNull null
                val v = embeddingOf(item) ?: return@mapNotNull null
                LabeledExample(item.info.id, category, v)
            }
            val weights = ExampleTuning.tune(graph.prompts, examples)
            val classifier = ImageClassifier(graph.prompts, examples, weights)
            items = items.map { item ->
                val v = if (item.needsModel) embeddingOf(item) else null
                item.copy(
                    label = userLabels[item.info.id],
                    prediction = v?.let { classifier.classify(it, excludeId = item.info.id) },
                )
            }
            evaluation = if (examples.isNotEmpty()) Evaluation.run(graph.prompts, examples, weights) else null
            _state.value = GalleryState.Ready(items, evaluation)
        }
    }

    private fun embeddingOf(item: GalleryItem): FloatArray? =
        graph.embeddings.get(item.info.id, item.info.sizeBytes, item.info.dateModifiedMs)

    /** Writes the scan summary (see [ScanReport]) to a file the user picked. */
    fun saveLog(target: Uri, onDone: (Result<Unit>) -> Unit) {
        val ready = _state.value as? GalleryState.Ready ?: return onDone(Result.failure(IllegalStateException("아직 스캔이 끝나지 않았습니다")))
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    val p = progress.value
                    val speed = if (p?.running == true) "skipped (analysis running)" else
                        runCatching { SpeedTest.run(app) }.getOrElse { "failed: ${it.message}" }
                    val text = ScanReport.build(
                        ready.items.map { ScanReport.Entry(it.info, it.classification, it.date, it.copies, it.prediction, it.label) },
                        linkedMapOf(
                            "app version" to (version ?: "?"),
                            "android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                            "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                            "time zone" to ZoneId.systemDefault().id,
                            "written at" to Instant.now().toString(),
                            "embedding progress" to (p?.let { "${it.done}/${it.total}, running=${it.running}" } ?: "none this run"),
                            "embedding speed" to (p?.let { "decode ${it.decodeMs} ms + preprocess ${it.prepMs} ms + model ${it.modelMs} ms per image, backend ${it.backend}" } ?: "none this run"),
                            "promoted notifications allowed" to Notifications.promotedAllowed(app).toString(),
                            "model error" to (graph.modelError ?: "none"),
                            "speed test" to "\n  " + speed.replace("\n", "\n  "),
                        ),
                        ready.evaluation,
                    )
                    // Some providers (e.g. Google Drive) reject "wt"; the file is new, so "w" is fine there.
                    val out = runCatching { app.contentResolver.openOutputStream(target, "wt") }.getOrNull()
                        ?: app.contentResolver.openOutputStream(target, "w")
                        ?: error("파일을 열 수 없습니다")
                    out.use { it.write(text.toByteArray()) }
                }
            }
            onDone(result)
        }
    }

    private companion object {
        const val RECLASSIFY_EVERY = 25
    }
}
