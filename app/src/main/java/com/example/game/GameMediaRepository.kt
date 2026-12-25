package com.example.game

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class OutputVideoHandle(
    val displayName: String,
    val contentUri: Uri,
    val fileDescriptor: ParcelFileDescriptor,
    val isMediaStore: Boolean,
    val filePath: String? = null,
)

/**
 * Manages MP4 game recordings and PNG screenshots via MediaStore (Movies/GameRecordings,
 * Pictures/GameRecordings) with app-specific fallback on API 26–28.
 * Provides real playback URIs, thumbnails, rename, share, delete, and lossless MP4 trimming.
 */
class GameMediaRepository(private val context: Context) {

    fun createVideoOutput(label: String? = null): OutputVideoHandle? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safePrefix = label
            ?.replace(Regex("[^A-Za-z0-9_]"), "_")
            ?.trim('_')
            ?.take(18)
            ?.ifEmpty { "Game" }
            ?: "Game"
        val fileName = "${safePrefix}_$stamp.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = runCatching {
                context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()

            if (uri != null) {
                val pfd = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "rw")
                }.getOrNull()
                if (pfd != null) {
                    return OutputVideoHandle(
                        displayName = fileName,
                        contentUri = uri,
                        fileDescriptor = pfd,
                        isMediaStore = true,
                    )
                } else {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
            }
        }

        val dir = getAppVideosDir(context)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        val pfd = runCatching {
            ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }.getOrNull() ?: return null

        return OutputVideoHandle(
            displayName = fileName,
            contentUri = Uri.fromFile(file),
            fileDescriptor = pfd,
            isMediaStore = false,
            filePath = file.absolutePath,
        )
    }

    fun finalizeVideoOutput(handle: OutputVideoHandle, keep: Boolean) {
        runCatching { handle.fileDescriptor.close() }
        if (handle.isMediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (keep) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                runCatching { context.contentResolver.update(handle.contentUri, values, null, null) }
            } else {
                runCatching { context.contentResolver.delete(handle.contentUri, null, null) }
            }
        } else if (!keep) {
            handle.filePath?.let { path -> runCatching { File(path).delete() } }
        }
    }

    suspend fun saveScreenshot(bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "GameShot_$stamp.png"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER_NAME")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = runCatching {
                context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
            if (uri != null) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: false
                }.getOrDefault(false)
                if (ok) {
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    runCatching { context.contentResolver.update(uri, done, null, null) }
                    return@withContext true
                } else {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
            }
        }

        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?.let { File(it, FOLDER_NAME) }
            ?: File(context.filesDir, "GameScreenshots")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        runCatching {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }.getOrDefault(false)
    }

    suspend fun loadVideos(): List<VideoRecordingItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<VideoRecordingItem>()
        val seenNames = mutableSetOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreVideos().forEach { item ->
                items.add(item)
                seenNames.add(item.displayName)
            }
        }

        queryAppStorageVideos().forEach { item ->
            if (seenNames.add(item.displayName)) {
                items.add(item)
            }
        }

        items.sortedByDescending { it.dateAddedMillis }
    }

    suspend fun loadThumbnail(item: VideoRecordingItem): Bitmap? = withContext(Dispatchers.IO) {
        if (item.isMediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = runCatching {
                context.contentResolver.loadThumbnail(item.contentUri, Size(360, 220), null)
            }.getOrNull()
            if (loaded != null) return@withContext loaded
        }

        val retriever = MediaMetadataRetriever()
        return@withContext try {
            val loadedFrame = if (item.isMediaStore) {
                retriever.setDataSource(context, item.contentUri)
                retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
            } else {
                val path = item.filePath
                if (path != null) {
                    retriever.setDataSource(path)
                    retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.frameAtTime
                } else {
                    null
                }
            }
            loadedFrame
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun renameVideo(item: VideoRecordingItem, rawNewName: String): String? = withContext(Dispatchers.IO) {
        val cleanBase = rawNewName
            .removeSuffix(".mp4")
            .removeSuffix(".MP4")
            .replace(Regex("[^A-Za-z0-9_\\- ]"), "")
            .trim()
            .take(48)
        if (cleanBase.isEmpty()) return@withContext null
        val targetName = "$cleanBase.mp4"

        return@withContext try {
            if (item.isMediaStore) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, targetName)
                }
                val rows = context.contentResolver.update(item.contentUri, values, null, null)
                if (rows > 0) targetName else null
            } else {
                val oldFile = item.filePath?.let { File(it) } ?: return@withContext null
                if (!oldFile.exists()) return@withContext null
                val dest = File(oldFile.parentFile, targetName)
                if (dest.exists()) return@withContext null
                if (oldFile.renameTo(dest)) targetName else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Rename failed for ${item.displayName}", e)
            null
        }
    }

    suspend fun deleteVideo(item: VideoRecordingItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.isMediaStore) {
                context.contentResolver.delete(item.contentUri, null, null) > 0
            } else {
                val file = item.filePath?.let { File(it) } ?: return@withContext false
                file.exists() && file.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Delete failed for ${item.displayName}", e)
            false
        }
    }

    fun buildShareIntent(item: VideoRecordingItem): Intent {
        val shareUri: Uri = if (item.isMediaStore) {
            item.contentUri
        } else {
            val file = item.filePath?.let { File(it) }
            if (file != null && file.exists()) {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
            } else {
                item.contentUri
            }
        }

        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, item.displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Losslessly trims [item] between [startMs] and [endMs] using MediaExtractor + MediaMuxer
     * and writes a brand-new MP4 clip to Movies/GameRecordings.
     */
    suspend fun trimVideo(
        item: VideoRecordingItem,
        startMs: Long,
        endMs: Long,
    ): String? = withContext(Dispatchers.IO) {
        if (endMs <= startMs + 500L) return@withContext null
        val startUs = startMs * 1000L
        val endUs = endMs * 1000L

        val baseName = item.displayName.removeSuffix(".mp4").take(24)
        val outputHandle = createVideoOutput("${baseName}_trim") ?: return@withContext null

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var success = false

        try {
            if (item.isMediaStore) {
                extractor.setDataSource(context, item.contentUri, null)
            } else {
                val path = item.filePath ?: return@withContext null
                extractor.setDataSource(path)
            }

            muxer = MediaMuxer(
                outputHandle.fileDescriptor.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )

            val trackIndexMap = mutableMapOf<Int, Int>()
            var maxBufferSize = 512 * 1024

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val dstIndex = muxer.addTrack(format)
                    trackIndexMap[i] = dstIndex
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        val size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                        if (size > maxBufferSize) maxBufferSize = size
                    }
                }
            }

            if (trackIndexMap.isEmpty()) return@withContext null

            muxer.start()
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val bufferInfo = MediaCodec.BufferInfo()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val firstPtsByTrack = mutableMapOf<Int, Long>()
            while (true) {
                val sampleTrack = extractor.sampleTrackIndex
                if (sampleTrack < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L || sampleTimeUs > endUs) {
                    if (sampleTimeUs > endUs) break
                    extractor.advance()
                    continue
                }

                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break

                val dstTrack = trackIndexMap[sampleTrack]
                if (dstTrack != null) {
                    val basePts = firstPtsByTrack.getOrPut(dstTrack) { sampleTimeUs }
                    bufferInfo.offset = 0
                    bufferInfo.size = size
                    bufferInfo.presentationTimeUs = (sampleTimeUs - basePts).coerceAtLeast(0L)
                    bufferInfo.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                    success = true
                }
                extractor.advance()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Video trim failed for ${item.displayName}", e)
            success = false
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            finalizeVideoOutput(outputHandle, keep = success)
        }

        if (success) outputHandle.displayName else null
    }

    private fun queryMediaStoreVideos(): List<VideoRecordingItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val results = mutableListOf<VideoRecordingItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    if (!name.endsWith(".mp4", ignoreCase = true)) continue
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )
                    results.add(
                        VideoRecordingItem(
                            id = "v_ms_$id",
                            displayName = name,
                            contentUri = uri,
                            dateAddedMillis = cursor.getLong(dateCol) * 1000L,
                            durationMillis = cursor.getLong(durCol),
                            sizeBytes = size,
                            width = cursor.getInt(wCol),
                            height = cursor.getInt(hCol),
                            isMediaStore = true,
                        ),
                    )
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "MediaStore video query failed", e)
        }
        return results
    }

    private fun queryAppStorageVideos(): List<VideoRecordingItem> {
        val dir = getAppVideosDir(context)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles { file ->
            file.isFile && file.name.endsWith(".mp4", ignoreCase = true) && file.length() > 1024L
        }?.map { file ->
            val meta = readVideoMeta(file.absolutePath)
            VideoRecordingItem(
                id = "v_file_${file.absolutePath.hashCode()}",
                displayName = file.name,
                contentUri = Uri.fromFile(file),
                dateAddedMillis = file.lastModified(),
                durationMillis = meta.first,
                sizeBytes = file.length(),
                width = meta.second,
                height = meta.third,
                isMediaStore = false,
                filePath = file.absolutePath,
            )
        }.orEmpty()
    }

    private fun readVideoMeta(path: String): Triple<Long, Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            Triple(dur, w, h)
        } catch (_: Exception) {
            Triple(0L, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        private const val TAG = "GameMediaRepository"
        const val FOLDER_NAME = "GameRecordings"

        fun getAppVideosDir(context: Context): File {
            return context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?.let { File(it, FOLDER_NAME) }
                ?: File(context.filesDir, FOLDER_NAME)
        }
    }
}
