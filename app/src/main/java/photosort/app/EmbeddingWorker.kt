package photosort.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Size
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import photosort.core.ClipEmbedder
import photosort.core.ImagePreprocessor
import photosort.core.MediaInfo

/**
 * Computes image embeddings for every photo that still needs one, in the
 * background with a foreground-service notification showing progress.
 */
class EmbeddingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        val todo = graph.scanLibrary().filter {
            it.needsModel && !it.info.mimeType.startsWith("video/") &&
                graph.embeddings.get(it.info.id, it.info.sizeBytes, it.info.dateModifiedMs) == null
        }
        if (todo.isEmpty()) {
            graph.progressFlow.value = graph.progressFlow.value?.copy(running = false)
            return Result.success()
        }
        Notifications.ensureChannel(applicationContext)
        runCatching { setForeground(foregroundInfo(0, todo.size)) }

        val embedder = runCatching {
            val bytes = applicationContext.assets.open(MODEL_ASSET).use { it.readBytes() }
            ClipEmbedder(bytes, threads = 4, xnnpack = true)
        }.getOrElse {
            graph.modelError = "모델을 불러오지 못했습니다: ${it.message}"
            graph.progressFlow.value = EmbeddingProgress(0, todo.size, null, null, null, null, running = false)
            return Result.failure()
        }

        var decodeTotal = 0L
        var prepTotal = 0L
        var modelTotal = 0L
        var lastNotified = 0L
        var done = 0
        embedder.use {
            for (item in todo) {
                if (!currentCoroutineContext().isActive) break
                val t0 = SystemClock.elapsedRealtime()
                val pixels = loadPixels(item.info)
                val t1 = SystemClock.elapsedRealtime()
                val tensor = pixels?.let { (argb, w, h) -> ImagePreprocessor.toTensor(argb, w, h) }
                val t2 = SystemClock.elapsedRealtime()
                if (tensor != null) {
                    graph.embeddings.put(item.info.id, item.info.sizeBytes, item.info.dateModifiedMs, it.embedTensor(tensor))
                }
                val t3 = SystemClock.elapsedRealtime()
                decodeTotal += t1 - t0
                prepTotal += t2 - t1
                modelTotal += t3 - t2
                done++
                graph.progressFlow.value = EmbeddingProgress(
                    done, todo.size, decodeTotal / done, prepTotal / done, modelTotal / done, it.backend, running = true,
                )
                if (done % SAVE_EVERY == 0) graph.embeddings.save()
                // Android drops notification updates sent too often; twice a second is plenty.
                if (t3 - lastNotified >= 500 || done == todo.size) {
                    lastNotified = t3
                    runCatching { setForeground(foregroundInfo(done, todo.size)) }
                }
            }
        }
        graph.embeddings.save()
        graph.progressFlow.value = graph.progressFlow.value?.copy(running = false)
        Notifications.showFinished(applicationContext, done)
        return Result.success()
    }

    private fun foregroundInfo(done: Int, total: Int): ForegroundInfo {
        val n = Notifications.progress(applicationContext, done, total)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(Notifications.PROGRESS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(Notifications.PROGRESS_ID, n)
        }
    }

    /** A ~512px thumbnail from MediaStore, as ARGB pixels. */
    private fun loadPixels(info: MediaInfo): Triple<IntArray, Int, Int>? = runCatching {
        var bmp = applicationContext.contentResolver.loadThumbnail(MediaScanner.contentUri(info), Size(512, 512), null)
        if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        Triple(argb, bmp.width, bmp.height)
    }.getOrNull()

    companion object {
        const val MODEL_ASSET = "mobileclip_s0_vision.onnx"
        private const val SAVE_EVERY = 50
        private const val WORK_NAME = "embeddings"

        /** Starts the analysis unless it is already running ([restart] replaces a running one). */
        fun start(context: Context, restart: Boolean = false) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EmbeddingWorker>().build(),
            )
        }
    }
}

object Notifications {
    const val PROGRESS_ID = 1
    private const val DONE_ID = 2
    private const val CHANNEL = "analysis"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            // Live Updates need a channel above IMPORTANCE_MIN; no sound, the updates are frequent.
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "AI 분류 진행", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(context: Context, done: Int, total: Int): Notification {
        val percent = if (total > 0) done * 100 / total else 0
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("사진 AI 분류 중")
            .setContentText("$done / ${total}장 ($percent%)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openApp(context))
        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16 Live Update: shown as a promoted chip / Samsung Now Bar when allowed.
            b.setStyle(
                Notification.ProgressStyle()
                    .setProgressSegments(listOf(Notification.ProgressStyle.Segment(total.coerceAtLeast(1))))
                    .setProgress(done),
            )
            b.setShortCriticalText("$percent%")
            b.extras.putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        } else {
            b.setProgress(total, done, false)
        }
        return b.build()
    }

    fun showFinished(context: Context, done: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching {
            nm.notify(
                DONE_ID,
                Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_gallery)
                    .setContentTitle("사진 AI 분류 완료")
                    .setContentText("${done}장을 분석했습니다")
                    .setAutoCancel(true)
                    .setContentIntent(openApp(context))
                    .build(),
            )
        }
    }

    /** "true"/"false" on Android 16+, where Live Updates exist; "n/a" before. */
    fun promotedAllowed(context: Context): String =
        if (Build.VERSION.SDK_INT >= 36) {
            context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications().toString()
        } else {
            "n/a"
        }

    /** Same key as androidx NotificationCompat's setRequestPromotedOngoing; not public in API 36.0. */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
}
