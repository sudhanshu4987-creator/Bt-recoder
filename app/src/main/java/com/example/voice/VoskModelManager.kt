package com.example.voice

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

data class VoskModelsState(
    val enInstalled: Boolean = false,
    val hiInstalled: Boolean = false,
    val isDownloading: Boolean = false,
    val currentModelLabel: String = "",
    val progress: Float = 0f,
    val errorMessage: String? = null,
) {
    val anyInstalled: Boolean
        get() = enInstalled || hiInstalled

    val allInstalled: Boolean
        get() = enInstalled && hiInstalled
}

/**
 * Manages one-time download (or bundled assets unpack) of offline small English and Hindi
 * Vosk speech models into internal storage (`filesDir/vosk_models/`).
 */
object VoskModelManager {

    private const val TAG = "VoskModelManager"

    // Small mobile-optimized official Alpha Cephei models (~36 MB EN-IN + ~42 MB HI)
    private const val EN_DIR_NAME = "en-small"
    private const val HI_DIR_NAME = "hi-small"

    private const val EN_ASSET_PATH = "vosk-model-en"
    private const val HI_ASSET_PATH = "vosk-model-hi"

    private const val EN_MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    private const val HI_MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip"

    private val downloadMutex = Mutex()

    private val _state = MutableStateFlow(VoskModelsState())
    val state: StateFlow<VoskModelsState> = _state.asStateFlow()

    fun refreshStatus(context: Context): VoskModelsState {
        val enReady = isModelDirectoryValid(getModelDir(context, EN_DIR_NAME)) ||
            hasAssetDirectory(context, EN_ASSET_PATH)
        val hiReady = isModelDirectoryValid(getModelDir(context, HI_DIR_NAME)) ||
            hasAssetDirectory(context, HI_ASSET_PATH)
        val updated = _state.value.copy(
            enInstalled = enReady,
            hiInstalled = hiReady,
        )
        _state.value = updated
        return updated
    }

    fun getEnglishModelPath(context: Context): String? {
        val dir = getModelDir(context, EN_DIR_NAME)
        return if (isModelDirectoryValid(dir)) dir.absolutePath else null
    }

    fun getHindiModelPath(context: Context): String? {
        val dir = getModelDir(context, HI_DIR_NAME)
        return if (isModelDirectoryValid(dir)) dir.absolutePath else null
    }

    /**
     * Ensures both small English and Hindi offline Vosk models are extracted in app storage.
     * Uses bundled assets if present; otherwise downloads once over HTTPS with progress updates.
     */
    suspend fun ensureModelsReady(context: Context): Boolean = downloadMutex.withLock {
        val appContext = context.applicationContext
        val current = refreshStatus(appContext)
        val enDir = getModelDir(appContext, EN_DIR_NAME)
        val hiDir = getModelDir(appContext, HI_DIR_NAME)

        if (isModelDirectoryValid(enDir) && isModelDirectoryValid(hiDir)) {
            _state.value = current.copy(
                enInstalled = true,
                hiInstalled = true,
                isDownloading = false,
                progress = 1f,
                errorMessage = null,
            )
            return true
        }

        _state.value = _state.value.copy(
            isDownloading = true,
            progress = 0f,
            errorMessage = null,
        )

        return withContext(Dispatchers.IO) {
            try {
                if (!isModelDirectoryValid(enDir)) {
                    _state.value = _state.value.copy(
                        currentModelLabel = "English (small, ~36 MB)",
                        progress = 0.02f,
                    )
                    if (hasAssetDirectory(appContext, EN_ASSET_PATH)) {
                        copyAssetFolder(appContext, EN_ASSET_PATH, enDir)
                    } else {
                        downloadAndExtractZip(
                            urlString = EN_MODEL_URL,
                            targetDir = enDir,
                            progressStart = 0f,
                            progressEnd = 0.5f,
                        )
                    }
                    _state.value = _state.value.copy(enInstalled = isModelDirectoryValid(enDir))
                }

                if (!isModelDirectoryValid(hiDir)) {
                    _state.value = _state.value.copy(
                        currentModelLabel = "Hindi / हिंदी (small, ~42 MB)",
                        progress = 0.52f,
                    )
                    if (hasAssetDirectory(appContext, HI_ASSET_PATH)) {
                        copyAssetFolder(appContext, HI_ASSET_PATH, hiDir)
                    } else {
                        downloadAndExtractZip(
                            urlString = HI_MODEL_URL,
                            targetDir = hiDir,
                            progressStart = 0.5f,
                            progressEnd = 1f,
                        )
                    }
                    _state.value = _state.value.copy(hiInstalled = isModelDirectoryValid(hiDir))
                }

                val ready = isModelDirectoryValid(enDir) || isModelDirectoryValid(hiDir)
                _state.value = _state.value.copy(
                    enInstalled = isModelDirectoryValid(enDir),
                    hiInstalled = isModelDirectoryValid(hiDir),
                    isDownloading = false,
                    currentModelLabel = "",
                    progress = if (ready) 1f else 0f,
                    errorMessage = if (ready) null else "Models could not be verified.",
                )
                ready
            } catch (e: Exception) {
                Log.e(TAG, "Failed to install Vosk offline models", e)
                _state.value = _state.value.copy(
                    enInstalled = isModelDirectoryValid(enDir),
                    hiInstalled = isModelDirectoryValid(hiDir),
                    isDownloading = false,
                    currentModelLabel = "",
                    progress = 0f,
                    errorMessage = e.localizedMessage ?: "Download failed. Check internet connection.",
                )
                false
            }
        }
    }

    private fun getModelDir(context: Context, subDir: String): File {
        val root = File(context.filesDir, "vosk_models")
        if (!root.exists()) root.mkdirs()
        return File(root, subDir)
    }

    private fun isModelDirectoryValid(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val hasConf = File(dir, "conf").isDirectory || File(dir, "am").isDirectory
        val hasGraph = File(dir, "graph").isDirectory || File(dir, "final.mdl").exists()
        val hasMarker = File(dir, ".ready").exists()
        return hasMarker && (hasConf || hasGraph)
    }

    private fun hasAssetDirectory(context: Context, assetPath: String): Boolean {
        return runCatching {
            val entries = context.assets.list(assetPath)
            entries != null && entries.isNotEmpty()
        }.getOrDefault(false)
    }

    private fun copyAssetFolder(context: Context, assetPath: String, targetDir: File) {
        val tempDir = File(targetDir.parentFile, "${targetDir.name}_tmp")
        if (tempDir.exists()) tempDir.deleteRecursively()
        tempDir.mkdirs()

        copyAssetRecursive(context, assetPath, tempDir)
        File(tempDir, ".ready").writeText("ok")

        if (targetDir.exists()) targetDir.deleteRecursively()
        if (!tempDir.renameTo(targetDir)) {
            tempDir.copyRecursively(targetDir, overwrite = true)
            tempDir.deleteRecursively()
        }
    }

    private fun copyAssetRecursive(context: Context, assetPath: String, destDir: File) {
        val list = context.assets.list(assetPath).orEmpty()
        if (list.isEmpty()) {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            destDir.mkdirs()
            for (child in list) {
                copyAssetRecursive(context, "$assetPath/$child", File(destDir, child))
            }
        }
    }

    private fun downloadAndExtractZip(
        urlString: String,
        targetDir: File,
        progressStart: Float,
        progressEnd: Float,
    ) {
        val parent = targetDir.parentFile ?: throw IOException("Missing model root directory")
        val zipFile = File(parent, "${targetDir.name}.zip.tmp")
        val extractTemp = File(parent, "${targetDir.name}_extract_tmp")

        try {
            if (zipFile.exists()) zipFile.delete()
            if (extractTemp.exists()) extractTemp.deleteRecursively()
            extractTemp.mkdirs()

            val downloadSpan = (progressEnd - progressStart) * 0.80f
            val extractStart = progressStart + downloadSpan

            val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }

            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("Server returned HTTP $code for $urlString")
                }

                val totalBytes = connection.contentLengthLong.coerceAtLeast(1L)
                var downloadedBytes = 0L

                BufferedInputStream(connection.inputStream).use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            _state.value = _state.value.copy(
                                progress = (progressStart + downloadSpan * fraction).coerceIn(0f, 0.99f),
                            )
                        }
                        output.flush()
                    }
                }
            } finally {
                connection.disconnect()
            }

            _state.value = _state.value.copy(progress = extractStart.coerceIn(0f, 0.99f))
            unzipSafely(zipFile, extractTemp)

            // Vosk ZIPs wrap files inside a single top-level folder (e.g., vosk-model-small-en-in-0.4/)
            val topChildren = extractTemp.listFiles().orEmpty()
            val modelRoot = if (topChildren.size == 1 && topChildren[0].isDirectory) {
                topChildren[0]
            } else {
                extractTemp
            }

            File(modelRoot, ".ready").writeText("ok")

            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!modelRoot.renameTo(targetDir)) {
                modelRoot.copyRecursively(targetDir, overwrite = true)
            }

            _state.value = _state.value.copy(progress = progressEnd.coerceIn(0f, 1f))
        } finally {
            if (zipFile.exists()) zipFile.delete()
            if (extractTemp.exists()) extractTemp.deleteRecursively()
        }
    }

    /**
     * Extracts a ZIP archive while blocking Zip Slip path traversal outside [destDir].
     */
    private fun unzipSafely(zipFile: File, destDir: File) {
        val destCanonical = destDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                val outFile = File(destDir, entry.name)
                val outCanonical = outFile.canonicalPath
                if (!outCanonical.startsWith(destCanonical)) {
                    throw SecurityException("Blocked unsafe ZIP entry path: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        while (true) {
                            val count = zis.read(buffer)
                            if (count < 0) break
                            fos.write(buffer, 0, count)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
    }
}
