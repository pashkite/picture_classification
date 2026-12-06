package photosort.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Row
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import photosort.core.Category

class MainActivity : ComponentActivity() {
    private val viewModel: GalleryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                MediaPermissionGate(onGranted = { if (state is GalleryState.NeedsPermission) viewModel.load() }) {
                    GalleryScreen(state, viewModel)
                }
            }
        }
    }
}

private val mediaPermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

@Composable
private fun MediaPermissionGate(onGranted: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    fun granted() = mediaPermissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    var hasPermission by remember { mutableStateOf(granted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermission = granted()
    }
    LaunchedEffect(hasPermission) { if (hasPermission) onGranted() }

    if (hasPermission) {
        content()
    } else {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("갤러리의 사진과 동영상을 분류하려면 사진·동영상 접근 권한이 필요합니다.")
            Button(onClick = { launcher.launch(mediaPermissions) }, modifier = Modifier.padding(top = 16.dp)) {
                Text("권한 허용")
            }
        }
    }
}

@Composable
private fun GalleryScreen(state: GalleryState, viewModel: GalleryViewModel) {
    Scaffold { padding ->
        when (state) {
            GalleryState.NeedsPermission, GalleryState.Loading -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }

            is GalleryState.Ready -> ReadyScreen(state, viewModel, Modifier.padding(padding))
        }
    }
}

@Composable
private fun ReadyScreen(state: GalleryState.Ready, viewModel: GalleryViewModel, modifier: Modifier) {
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedName?.let(Category::valueOf)
    val shown = if (selected == null) state.items else state.items.filter { it.classification.category == selected }
    val byMonth = shown.groupBy { it.month }

    val context = LocalContext.current
    val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            viewModel.saveLog(uri) { result ->
                val message = if (result.isSuccess) "log.txt를 저장했습니다" else "저장 실패: ${result.exceptionOrNull()?.message}"
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("사진 ${state.items.size}개", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { saveLog.launch("log.txt") }) { Text("log.txt 저장") }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                FilterChip(
                    selected = selected == null,
                    onClick = { selectedName = null },
                    label = { Text("전체 ${state.items.size}") },
                )
            }
            items(Category.entries.filter { (state.counts[it] ?: 0) > 0 }) { category ->
                FilterChip(
                    selected = selected == category,
                    onClick = { selectedName = category.name },
                    label = { Text("${category.label} ${state.counts[category]}") },
                )
            }
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(96.dp), modifier = Modifier.fillMaxSize()) {
            byMonth.forEach { (month, items) ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "header-$month") {
                    Text(
                        text = month?.let { "${it.year}년 ${it.monthValue}월" } ?: "날짜 없음",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                items(items, key = { it.info.id }) { item -> Thumbnail(item) }
            }
        }
    }
}

@Composable
private fun Thumbnail(item: GalleryItem) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, item.info.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(MediaScanner.contentUri(item.info), Size(256, 256), null)
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(1.dp).background(Color.LightGray)) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = item.info.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        val label = item.classification.subcategory
        if (label != null) {
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 3.dp),
            )
        }
        if (!item.date.source.reliable) {
            // Marks a date guessed from when the file was added or changed.
            Text(
                text = "날짜?",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopEnd).background(Color(0x99B00020)).padding(horizontal = 3.dp),
            )
        }
    }
}
