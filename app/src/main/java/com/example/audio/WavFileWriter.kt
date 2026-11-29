package com.example.audio

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedRecordingResult(
    val displayName: String,
    val contentUri: Uri,
    val totalAudioBytes: Long,
    val sampleRateHz: Int,
)

/**
 * Streams 16-bit mono PCM audio to a staging WAV file and atomically finalizes the
 * 44-byte RIFF/WAVE header before publishing to Music/BTRecordings via MediaStore
 * (Android 10+) or app-specific Music/BTRecordings storage (Android 8-9 / fallback).
 */
class WavFileWriter(
    private val context: Context,
    private val sampleRateHz: Int,
    private val channels: Int = 1,
    private val bitsPerSample: Int = 16,
) {
    val fileName: String = buildFileName()
    private val stagingFile: File = createStagingFile(fileName)
    private var outputStream: BufferedOutputStream? = null
    private var totalPcmBytes: Long = 0L
    private var finalized: Boolean = false

    fun open() {
        val fos = FileOutputStream(stagingFile)
        val bos = BufferedOutputStream(fos, 8192)
        // Reserve 44-byte RIFF WAV header placeholder
        bos.write(buildWavHeader(0L))
        outputStream = bos
    }

    fun writePcmSamples(buffer: ShortArray, sampleCount: Int) {
        val stream = outputStream ?: return
        if (sampleCount <= 0) return

        val byteBuffer = ByteArray(sampleCount * 2)
        var byteIndex = 0
        for (i in 0 until sampleCount) {
            val sample = buffer[i].toInt()
            byteBuffer[byteIndex++] = (sample and 0xFF).toByte()
            byteBuffer[byteIndex++] = ((sample shr 8) and 0xFF).toByte()
        }
        stream.write(byteBuffer)
        totalPcmBytes += byteBuffer.size
    }

    /**
     * Flushes audio, patches the RIFF/WAVE header with exact lengths, and publishes
     * to Music/BTRecordings. Safe to call on normal Stop or mid-recording disconnect.
     */
    fun finalizeAndPublish(): SavedRecordingResult? {
        if (finalized) return null
        finalized = true

        runCatching {
            outputStream?.flush()
            outputStream?.close()
        }
        outputStream = null

        if (totalPcmBytes <= 0L || !stagingFile.exists()) {
            stagingFile.delete()
            return null
        }

        // Patch final RIFF & data chunk sizes at byte offset 0
        runCatching {
            RandomAccessFile(stagingFile, "rw").use { raf ->
                raf.seek(0L)
                raf.write(buildWavHeader(totalPcmBytes))
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed to patch WAV header", e)
        }

        // Publish into MediaStore Music/BTRecordings on Android 10+ (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(stagingFile)?.let { uri ->
                stagingFile.delete()
                return SavedRecordingResult(
                    displayName = fileName,
                    contentUri = uri,
                    totalAudioBytes = totalPcmBytes,
                    sampleRateHz = sampleRateHz,
                )
            }
        }

        // Android 8-9 or fallback: move into app-specific Music/BTRecordings folder
        val targetFile = moveToAppMusicDirectory(stagingFile)
        return SavedRecordingResult(
            displayName = targetFile.name,
            contentUri = Uri.fromFile(targetFile),
            totalAudioBytes = totalPcmBytes,
            sampleRateHz = sampleRateHz,
        )
    }

    fun abortAndDelete() {
        finalized = true
        runCatching { outputStream?.close() }
        outputStream = null
        stagingFile.delete()
    }

    private fun publishToMediaStore(sourceFile: File): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null

        val resolver = context.contentResolver
        val durationMs = ((totalPcmBytes * 1000L) / (sampleRateHz * channels * (bitsPerSample / 8))).coerceAtLeast(0L)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME")
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.DURATION, durationMs)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        val itemUri = runCatching {
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return null

        return try {
            resolver.openOutputStream(itemUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 16384)
                }
            } ?: throw IllegalStateException("Unable to open MediaStore output stream")

            val publishValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
            itemUri
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing WAV to MediaStore; falling back to app storage", e)
            runCatching { resolver.delete(itemUri, null, null) }
            null
        }
    }

    private fun moveToAppMusicDirectory(sourceFile: File): File {
        val dir = getAppRecordingsDir(context)
        if (!dir.exists()) dir.mkdirs()
        val destFile = File(dir, fileName)
        if (!sourceFile.renameTo(destFile)) {
            sourceFile.copyTo(destFile, overwrite = true)
            sourceFile.delete()
        }
        return destFile
    }

    private fun createStagingFile(name: String): File {
        val pendingDir = File(context.cacheDir, "bt_pending")
        if (!pendingDir.exists()) pendingDir.mkdirs()
        return File(pendingDir, name)
    }

    private fun buildWavHeader(pcmDataSize: Long): ByteArray {
        val byteRate = sampleRateHz * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val riffChunkSize = (36L + pcmDataSize).toInt()
        val dataChunkSize = pcmDataSize.toInt()

        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            // RIFF header
            put('R'.code.toByte())
            put('I'.code.toByte())
            put('F'.code.toByte())
            put('F'.code.toByte())
            putInt(riffChunkSize)
            put('W'.code.toByte())
            put('A'.code.toByte())
            put('V'.code.toByte())
            put('E'.code.toByte())

            // fmt sub-chunk
            put('f'.code.toByte())
            put('m'.code.toByte())
            put('t'.code.toByte())
            put(' '.code.toByte())
            putInt(16) // PCM subchunk1 size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())

            // data sub-chunk
            put('d'.code.toByte())
            put('a'.code.toByte())
            put('t'.code.toByte())
            put('a'.code.toByte())
            putInt(dataChunkSize)
        }.array()
    }

    private fun buildFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "BT_Mic_${stamp}.wav"
    }

    companion object {
        private const val TAG = "WavFileWriter"
        const val FOLDER_NAME = "BTRecordings"

        fun getAppRecordingsDir(context: Context): File {
            val externalMusic = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            return if (externalMusic != null) {
                File(externalMusic, FOLDER_NAME)
            } else {
                File(context.filesDir, FOLDER_NAME)
            }
        }
    }
}
