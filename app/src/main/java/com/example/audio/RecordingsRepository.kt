package com.example.audio

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RecordingItem(
    val id: String,
    val displayName: String,
    val contentUri: Uri,
    val dateAddedMillis: Long,
    val durationMillis: Long,
    val sizeBytes: Long,
    val sampleRateHz: Int?,
    val isMediaStore: Boolean,
    val filePath: String? = null,
)

private data class WavMetadata(
    val sampleRateHz: Int,
    val durationMillis: Long,
)

/**
 * Loads, shares, and deletes WAV recordings stored in Music/BTRecordings
 * (MediaStore on Android 10+ and app-specific Music/BTRecordings fallback).
 */
class RecordingsRepository(private val context: Context) {

    suspend fun loadRecordings(): List<RecordingItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<RecordingItem>()
        val seenNames = mutableSetOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreRecordings().forEach { item ->
                items.add(item)
                seenNames.add(item.displayName)
            }
        }

        queryAppStorageRecordings().forEach { item ->
            if (seenNames.add(item.displayName)) {
                items.add(item)
            }
        }

        items.sortedByDescending { it.dateAddedMillis }
    }

    suspend fun deleteRecording(item: RecordingItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.isMediaStore) {
                context.contentResolver.delete(item.contentUri, null, null) > 0
            } else {
                val file = item.filePath?.let { File(it) } ?: return@withContext false
                file.exists() && file.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete recording ${item.displayName}", e)
            false
        }
    }

    fun buildShareIntent(item: RecordingItem): Intent {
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
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, item.displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun queryMediaStoreRecordings(): List<RecordingItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val results = mutableListOf<RecordingItem>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%${Environment.DIRECTORY_MUSIC}/${WavFileWriter.FOLDER_NAME}%")
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    if (!name.endsWith(".wav", ignoreCase = true)) continue

                    val dateAddedSec = cursor.getLong(dateCol)
                    val durationFromStore = cursor.getLong(durCol)
                    val sizeBytes = cursor.getLong(sizeCol)
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )

                    val wavMeta = runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            parseWavHeader(stream, sizeBytes)
                        }
                    }.getOrNull()

                    results.add(
                        RecordingItem(
                            id = "ms_$id",
                            displayName = name,
                            contentUri = uri,
                            dateAddedMillis = dateAddedSec * 1000L,
                            durationMillis = if (durationFromStore > 0L) {
                                durationFromStore
                            } else {
                                wavMeta?.durationMillis ?: 0L
                            },
                            sizeBytes = sizeBytes,
                            sampleRateHz = wavMeta?.sampleRateHz,
                            isMediaStore = true,
                        ),
                    )
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "MediaStore query failed", e)
        }

        return results
    }

    private fun queryAppStorageRecordings(): List<RecordingItem> {
        val dir = WavFileWriter.getAppRecordingsDir(context)
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        return dir.listFiles { file ->
            file.isFile && file.name.endsWith(".wav", ignoreCase = true) && file.length() > 44L
        }?.map { file ->
            val wavMeta = runCatching {
                file.inputStream().use { parseWavHeader(it, file.length()) }
            }.getOrNull()

            RecordingItem(
                id = "file_${file.absolutePath.hashCode()}",
                displayName = file.name,
                contentUri = Uri.fromFile(file),
                dateAddedMillis = file.lastModified(),
                durationMillis = wavMeta?.durationMillis ?: 0L,
                sizeBytes = file.length(),
                sampleRateHz = wavMeta?.sampleRateHz,
                isMediaStore = false,
                filePath = file.absolutePath,
            )
        }.orEmpty()
    }

    private fun parseWavHeader(inputStream: InputStream, totalFileBytes: Long): WavMetadata? {
        val header = ByteArray(44)
        var readTotal = 0
        while (readTotal < 44) {
            val read = inputStream.read(header, readTotal, 44 - readTotal)
            if (read <= 0) return null
            readTotal += read
        }
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val channels = bb.getShort(22).toInt().coerceAtLeast(1)
        val sampleRate = bb.getInt(24)
        val bitsPerSample = bb.getShort(34).toInt().coerceAtLeast(8)
        val dataSize = bb.getInt(40).toLong().takeIf { it > 0L }
            ?: (totalFileBytes - 44L).coerceAtLeast(0L)

        if (sampleRate <= 0) return null
        val bytesPerSecond = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val durationMs = if (bytesPerSecond > 0L) (dataSize * 1000L) / bytesPerSecond else 0L
        return WavMetadata(sampleRateHz = sampleRate, durationMillis = durationMs)
    }

    companion object {
        private const val TAG = "RecordingsRepository"
    }
}
