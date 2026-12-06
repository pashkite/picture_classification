package photosort.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import photosort.core.Basis
import photosort.core.Category
import photosort.core.Classification
import photosort.core.ClipEmbedder
import photosort.core.DateResolver
import photosort.core.Evaluation
import photosort.core.ImageClassifier
import photosort.core.LabeledExample
import photosort.core.MediaInfo
import photosort.core.MetadataClassifier
import photosort.core.Prediction
import photosort.core.PromptBank
import photosort.core.ResolvedDate
import photosort.core.ScanReport
import java.io.File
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

data class EmbeddingProgress(val done: Int, val total: Int, val msPerImage: Long?)

sealed interface GalleryState {
    data object NeedsPermission : GalleryState
    data object Loading : GalleryState
    data class Ready(
        val items: List<GalleryItem>,
        val progress: EmbeddingProgress?,
        val evaluation: Evaluation?,
        val modelError: String? = null,
    ) : GalleryState {
        val counts: Map<Category, Int> = items.groupingBy { it.classification.category }.eachCount()
    }
}

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = MediaScanner(app.contentResolver)
    private val metadataClassifier = MetadataClassifier()
    private val dates = DateResolver()
    private val embeddings = EmbeddingStore(File(app.filesDir, "embeddings.bin"))
    private val labels = LabelStore(File(app.filesDir, "labels.tsv"))
    private val prompts by lazy { PromptBank.load() }

    private val _state = MutableStateFlow<GalleryState>(GalleryState.NeedsPermission)
    val state: StateFlow<GalleryState> = _state

    private var items: List<GalleryItem> = emptyList()
    private var progress: EmbeddingProgress? = null
    private var evaluation: Evaluation? = null
    private var modelError: String? = null
    private var embedJob: Job? = null
    private val reclassifyLock = Mutex()

    fun load() {
        _state.value = GalleryState.Loading
        viewModelScope.launch {
            items = withContext(Dispatchers.IO) {
                embeddings.load()
                labels.load()
                val scanned = scanner.scan()
                val groups = scanned.groupBy { info ->
                    if (info.sizeBytes != null && info.dateTakenMs != null) "${info.sizeBytes}:${info.dateTakenMs}" else "id:${info.id}"
                }
                groups.values.map { copies ->
                    // Prefer a copy outside the previous app's folders.
                    val keep = copies.firstOrNull { "PersonalMediaSorter" !in it.relativePath } ?: copies.first()
                    GalleryItem(keep, metadataClassifier.classify(keep), dates.resolve(keep), copies.size)
                }.sortedByDescending { it.date.instant }
            }
            reclassify()
            startEmbedding()
        }
    }

    /** Sets or clears the user's category for a photo; it becomes an example for the others. */
    fun setLabel(item: GalleryItem, category: Category?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { labels.set(item.info.id, category) }
            reclassify()
        }
    }

    private suspend fun reclassify() = withContext(Dispatchers.Default) { reclassifyLock.withLock {
        val userLabels = labels.all()
        val examples = items.mapNotNull { item ->
            val category = userLabels[item.info.id] ?: return@mapNotNull null
            val v = embeddingOf(item) ?: return@mapNotNull null
            LabeledExample(item.info.id, category, v)
        }
        val classifier = ImageClassifier(prompts, examples)
        items = items.map { item ->
            val v = if (item.needsModel) embeddingOf(item) else null
            item.copy(
                label = userLabels[item.info.id],
                prediction = v?.let { classifier.classify(it, excludeId = item.info.id) },
            )
        }
        evaluation = if (examples.isNotEmpty()) Evaluation.run(prompts, examples) else null
        publish()
    } }

    private fun embeddingOf(item: GalleryItem): FloatArray? =
        embeddings.get(item.info.id, item.info.sizeBytes, item.info.dateModifiedMs)

    private fun publish() {
        _state.value = GalleryState.Ready(items, progress, evaluation, modelError)
    }

    private fun startEmbedding() {
        if (embedJob?.isActive == true) return
        embedJob = viewModelScope.launch(Dispatchers.Default) {
            val todo = items.filter { it.needsModel && embeddingOf(it) == null && !it.info.mimeType.startsWith("video/") }
            if (todo.isEmpty()) return@launch
            val embedder = runCatching {
                val bytes = getApplication<Application>().assets.open(MODEL_ASSET).use { it.readBytes() }
                ClipEmbedder(bytes)
            }.getOrElse {
                modelError = "모델을 불러오지 못했습니다: ${it.message}"
                publish()
                return@launch
            }
            embedder.use {
                var timeTotal = 0L
                todo.forEachIndexed { i, item ->
                    if (!isActive) return@use
                    val started = SystemClock.elapsedRealtime()
                    val pixels = loadPixels(item.info)
                    if (pixels != null) {
                        val (argb, w, h) = pixels
                        embeddings.put(item.info.id, item.info.sizeBytes, item.info.dateModifiedMs, it.embed(argb, w, h))
                    }
                    timeTotal += SystemClock.elapsedRealtime() - started
                    val done = i + 1
                    progress = EmbeddingProgress(done, todo.size, timeTotal / done)
                    if (done % SAVE_EVERY == 0 || done == todo.size) {
                        embeddings.save()
                        reclassify()
                    } else if (done % 10 == 0) {
                        publish()
                    }
                }
            }
            progress = progress?.copy(done = todo.size)
            publish()
        }
    }

    /** A ~512px thumbnail from MediaStore, as ARGB pixels. */
    private fun loadPixels(info: MediaInfo): Triple<IntArray, Int, Int>? = runCatching {
        val resolver = getApplication<Application>().contentResolver
        var bmp = resolver.loadThumbnail(MediaScanner.contentUri(info), Size(512, 512), null)
        if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        Triple(argb, bmp.width, bmp.height)
    }.getOrNull()

    /** Writes the scan summary (see [ScanReport]) to a file the user picked. */
    fun saveLog(target: Uri, onDone: (Result<Unit>) -> Unit) {
        val ready = _state.value as? GalleryState.Ready ?: return onDone(Result.failure(IllegalStateException("아직 스캔이 끝나지 않았습니다")))
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    val text = ScanReport.build(
                        ready.items.map { ScanReport.Entry(it.info, it.classification, it.date, it.copies, it.prediction, it.label) },
                        linkedMapOf(
                            "app version" to (version ?: "?"),
                            "android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                            "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                            "time zone" to ZoneId.systemDefault().id,
                            "written at" to Instant.now().toString(),
                            "embedding progress" to (ready.progress?.let { "${it.done}/${it.total}, ${it.msPerImage} ms/image" } ?: "none"),
                            "model error" to (ready.modelError ?: "none"),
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
        const val MODEL_ASSET = "mobileclip_s0_vision.onnx"
        const val SAVE_EVERY = 100
    }
}
