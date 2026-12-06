package photosort.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import photosort.core.Category
import photosort.core.Classification
import photosort.core.DateResolver
import photosort.core.MediaInfo
import photosort.core.MetadataClassifier
import photosort.core.ResolvedDate
import photosort.core.ScanReport
import android.net.Uri
import android.os.Build
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

data class GalleryItem(
    val info: MediaInfo,
    val classification: Classification,
    val date: ResolvedDate,
) {
    val month: YearMonth? = date.instant?.atZone(ZoneId.systemDefault())?.let(YearMonth::from)
}

sealed interface GalleryState {
    data object NeedsPermission : GalleryState
    data object Loading : GalleryState
    data class Ready(val items: List<GalleryItem>) : GalleryState {
        val counts: Map<Category, Int> = items.groupingBy { it.classification.category }.eachCount()
    }
}

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = MediaScanner(app.contentResolver)
    private val classifier = MetadataClassifier()
    private val dates = DateResolver()

    private val _state = MutableStateFlow<GalleryState>(GalleryState.NeedsPermission)
    val state: StateFlow<GalleryState> = _state

    fun load() {
        _state.value = GalleryState.Loading
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                scanner.scan().map { GalleryItem(it, classifier.classify(it), dates.resolve(it)) }
                    .sortedByDescending { it.date.instant }
            }
            _state.value = GalleryState.Ready(items)
        }
    }

    /** Writes the scan summary (see [ScanReport]) to a file the user picked. */
    fun saveLog(target: Uri, onDone: (Result<Unit>) -> Unit) {
        val ready = _state.value as? GalleryState.Ready ?: return onDone(Result.failure(IllegalStateException("아직 스캔이 끝나지 않았습니다")))
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                    val text = ScanReport.build(
                        ready.items.map { ScanReport.Entry(it.info, it.classification, it.date) },
                        linkedMapOf(
                            "app version" to (version ?: "?"),
                            "android" to "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                            "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                            "time zone" to ZoneId.systemDefault().id,
                            "written at" to Instant.now().toString(),
                        ),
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
}
