package com.ontu.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LocalMediaItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artistOrFolder: String,
    val durationMs: Long,
    val mimeType: String,
    val isVideo: Boolean
)

/**
 * Scans local Hi-Res audio (FLAC/WAV/ALAC/MP3/AAC/OGG) and local video (MP4/MKV/WebM)
 * via Android 17 scoped MediaStore.
 */
object LocalLibraryScanner {

    suspend fun scanAudio(context: Context, limit: Int = 200): List<LocalMediaItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<LocalMediaItem>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.MIME_TYPE
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 10000"
            val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"

            runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)

                    while (cursor.moveToNext() && items.size < limit) {
                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        items.add(
                            LocalMediaItem(
                                id = id,
                                uri = uri,
                                title = cursor.getString(titleCol) ?: "Unknown Track",
                                artistOrFolder = cursor.getString(artistCol) ?: "Local Audio",
                                durationMs = cursor.getLong(durCol),
                                mimeType = cursor.getString(mimeCol) ?: "audio/*",
                                isVideo = false
                            )
                        )
                    }
                }
            }
            items
        }

    suspend fun scanVideo(context: Context, limit: Int = 100): List<LocalMediaItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<LocalMediaItem>()
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.MIME_TYPE
            )
            val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"

            runCatching {
                context.contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                    val folderCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)

                    while (cursor.moveToNext() && items.size < limit) {
                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        items.add(
                            LocalMediaItem(
                                id = id,
                                uri = uri,
                                title = cursor.getString(titleCol) ?: "Unknown Video",
                                artistOrFolder = cursor.getString(folderCol) ?: "Local Video",
                                durationMs = cursor.getLong(durCol),
                                mimeType = cursor.getString(mimeCol) ?: "video/*",
                                isVideo = true
                            )
                        )
                    }
                }
            }
            items
        }
}
