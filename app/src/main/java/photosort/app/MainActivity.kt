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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import photosort.core.Basis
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
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            onGranted()
            // Optional: the progress notification. Analysis runs without it.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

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
    var editing by remember { mutableStateOf<GalleryItem?>(null) }
    // Multi-select: a long press starts it, then taps add or remove photos.
    var selection by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val selectedIds = remember(selection) { selection.toHashSet() }
    var bulkEditing by remember { mutableStateOf(false) }
    fun toggle(item: GalleryItem) {
        val id = item.info.id
        selection = if (id in selectedIds) selection - id else selection + id
    }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptyList() }
    if (bulkEditing) {
        BulkCategoryDialog(
            count = selection.size,
            onPick = { viewModel.setLabels(selection, it); bulkEditing = false; selection = emptyList() },
            onDismiss = { bulkEditing = false },
        )
    }
    var confirmReanalyze by remember { mutableStateOf(false) }
    if (confirmReanalyze) {
        AlertDialog(
            onDismissRequest = { confirmReanalyze = false },
            title = { Text("AI 분석 다시 하기") },
            text = { Text("저장된 AI 분석 결과를 지우고 모든 사진을 다시 분석합니다. 직접 지정한 분류는 그대로 남습니다. 몇 분 걸리며, 앱을 닫아도 계속됩니다.") },
            confirmButton = { TextButton(onClick = { confirmReanalyze = false; viewModel.reanalyze() }) { Text("다시 분석") } },
            dismissButton = { TextButton(onClick = { confirmReanalyze = false }) { Text("취소") } },
        )
    }
    editing?.let { item ->
        CategoryDialog(
            item = item,
            onPick = { viewModel.setLabel(item, it); editing = null },
            onDismiss = { editing = null },
        )
    }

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
            if (selection.isEmpty()) {
                Text("사진 ${state.items.size}개", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { confirmReanalyze = true }) { Text("다시 분석") }
                TextButton(onClick = { saveLog.launch("log.txt") }) { Text("log.txt 저장") }
            } else {
                Text("${selection.size}장 선택", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val all = shown.map { it.info.id }
                    selection = if (all.all { it in selectedIds }) emptyList() else (selection + all).distinct()
                }) { Text("모두") }
                TextButton(onClick = { bulkEditing = true }) { Text("분류 지정") }
                TextButton(onClick = { selection = emptyList() }) { Text("취소") }
            }
        }
        StatusLines(state, viewModel)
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
                items(items, key = { it.info.id }) { item ->
                    Thumbnail(
                        item,
                        selected = item.info.id in selectedIds,
                        onClick = { if (selection.isEmpty()) editing = item else toggle(item) },
                        onLongClick = { toggle(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLines(state: GalleryState.Ready, viewModel: GalleryViewModel) {
    val context = LocalContext.current
    val p by viewModel.progress.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
        viewModel.modelError?.let { Text(it, color = Color(0xFFB00020), style = MaterialTheme.typography.bodySmall) }
        p?.let { p ->
            if (p.running) {
                Text(
                    "AI 분석 중 ${p.done}/${p.total}" + (p.msPerImage?.let { " · 장당 ${it}ms" } ?: "") +
                        " · 앱을 닫아도 계속됩니다",
                    style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (Build.VERSION.SDK_INT >= 36 && Notifications.promotedAllowed(context) == "false") {
            TextButton(onClick = {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                }
            }) { Text("진행 상황을 Now Bar에 표시하려면 눌러서 허용") }
        }
        val e = state.evaluation
        if (e != null && e.labeled > 0) {
            Text(
                "직접 지정 ${e.labeled}장 · AI가 맞힌 비율 ${e.combinedCorrect * 100 / e.labeled}%" +
                    " (문장만 ${e.promptCorrect * 100 / e.labeled}%) · 확신해서 분류 ${e.combinedSorted}장",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text("사진을 눌러 분류를 직접 지정하면 AI의 예시가 됩니다. 길게 누르면 여러 장을 고를 수 있습니다.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CategoryDialog(item: GalleryItem, onPick: (Category?) -> Unit, onDismiss: () -> Unit) {
    val p = item.prediction
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("분류 지정") },
        text = {
            Column {
                Text(
                    "현재: ${item.classification.category.label} (${item.classification.basis.label()})" +
                        (p?.let { "\nAI 추측: ${it.guess.label} ${(it.confidence * 100).toInt()}%" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn {
                    items(Category.entries.filter { it != Category.UNSORTED }) { c ->
                        TextButton(onClick = { onPick(c) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (c == item.label) "✓ ${c.label}" else c.label)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (item.label != null) TextButton(onClick = { onPick(null) }) { Text("지정 해제") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun BulkCategoryDialog(count: Int, onPick: (Category?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${count}장 분류 지정") },
        text = {
            LazyColumn {
                items(Category.entries.filter { it != Category.UNSORTED }) { c ->
                    TextButton(onClick = { onPick(c) }, modifier = Modifier.fillMaxWidth()) { Text(c.label) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(null) }) { Text("지정 해제") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

private fun Basis.label() = when (this) {
    Basis.METADATA -> "파일 정보"
    Basis.MODEL -> "AI"
    Basis.USER -> "직접 지정"
    Basis.NONE -> "판단 못 함"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(item: GalleryItem, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, item.info.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(MediaScanner.contentUri(item.info), Size(256, 256), null)
            }.getOrNull()
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).padding(1.dp).background(Color.LightGray)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .then(if (selected) Modifier.border(4.dp, Color(0xFF1E88E5)) else Modifier),
    ) {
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
        val badge = when (item.classification.basis) {
            Basis.USER -> "✓"
            Basis.MODEL -> "AI"
            else -> null
        }?.let { if (item.copies > 1) "$it ×${item.copies}" else it } ?: if (item.copies > 1) "×${item.copies}" else null
        if (badge != null) {
            Text(
                text = badge,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0x99005A9C)).padding(horizontal = 3.dp),
            )
        }
        if (selected) {
            Box(Modifier.fillMaxSize().background(Color(0x551E88E5)))
            Text(
                text = "✔",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Center).background(Color(0xFF1E88E5)).padding(horizontal = 6.dp),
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
