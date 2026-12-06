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
}
