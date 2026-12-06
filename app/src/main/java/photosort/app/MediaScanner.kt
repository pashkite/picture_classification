package photosort.app

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import photosort.core.MediaInfo

/** Reads every image and video MediaStore knows about. */
class MediaScanner(private val resolver: ContentResolver) {

    fun scan(): List<MediaInfo> {
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.SIZE,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val items = mutableListOf<MediaInfo>()
        resolver.query(uri, projection, selection, args, null)?.use { c ->
            val id = c.getColumnIndexOrThrow(projection[0])
            val name = c.getColumnIndexOrThrow(projection[1])
            val path = c.getColumnIndexOrThrow(projection[2])
            val mime = c.getColumnIndexOrThrow(projection[3])
            val taken = c.getColumnIndexOrThrow(projection[4])
            val added = c.getColumnIndexOrThrow(projection[5])
            val modified = c.getColumnIndexOrThrow(projection[6])
            val size = c.getColumnIndexOrThrow(projection[7])
            while (c.moveToNext()) {
                items += MediaInfo(
                    id = c.getLong(id),
                    displayName = c.getString(name) ?: "",
                    relativePath = c.getString(path) ?: "",
                    mimeType = c.getString(mime) ?: "",
                    // DATE_TAKEN is in milliseconds; DATE_ADDED and DATE_MODIFIED are in seconds.
                    dateTakenMs = c.longOrNull(taken)?.takeIf { it > 0 },
                    dateAddedMs = c.longOrNull(added)?.takeIf { it > 0 }?.times(1000),
                    dateModifiedMs = c.longOrNull(modified)?.takeIf { it > 0 }?.times(1000),
                    sizeBytes = c.longOrNull(size)?.takeIf { it > 0 },
                )
            }
        }
        return items
    }

    private fun android.database.Cursor.longOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)

    companion object {
        fun contentUri(info: MediaInfo): Uri {
            val base = if (info.mimeType.startsWith("video/")) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            return ContentUris.withAppendedId(base, info.id)
        }
    }
}
