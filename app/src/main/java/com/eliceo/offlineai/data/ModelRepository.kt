package com.eliceo.offlineai.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class ModelTier { LIGHT, BALANCED, STRONG, CUSTOM }

enum class DeviceFit { RECOMMENDED, TIGHT_RAM, HIGH_RAM_REQUIRED }

/** Why a download or import failed. The UI maps each reason to an English / Spanish string. */
enum class ModelErrorReason {
    NO_URL,
    NOT_ENOUGH_STORAGE,
    HTTP_ERROR,
    NETWORK,
    INCOMPLETE,
    SAVE_FAILED,
    INVALID_FILE_TYPE,
    FILE_TOO_SMALL,
    OPEN_FAILED,
    UNKNOWN
}

data class ModelError(val reason: ModelErrorReason, val httpCode: Int? = null)

class ModelOperationException(
    val error: ModelError,
    cause: Throwable? = null
) : Exception(error.reason.name + (error.httpCode?.let { " (HTTP $it)" } ?: ""), cause)

private fun modelFailure(reason: ModelErrorReason, httpCode: Int? = null, cause: Throwable? = null) =
    Result.failure<LocalModel>(ModelOperationException(ModelError(reason, httpCode), cause))

data class DeviceHardwareInfo(
    val totalRamGb: Double,
    val freeStorageGb: Double
)

data class LocalModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val tier: ModelTier,
    val minRamGb: Double,
    val sizeBytes: Long,
    val isBuiltIn: Boolean,
    val isInstalled: Boolean,
    val filePath: String?,
    val downloadUrl: String? = null
)

class ModelRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val modelsDir: File
        get() = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "models").apply {
            if (!exists()) mkdirs()
        }

    private val legacyAdbFile: File
        get() = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "model.litertlm")

    fun getHardwareInfo(): DeviceHardwareInfo {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalRamGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)

        val stat = StatFs(modelsDir.absolutePath)
        val freeStorageGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)

        return DeviceHardwareInfo(
            totalRamGb = totalRamGb,
            freeStorageGb = freeStorageGb
        )
    }

    /**
     * Android reports totalMem in GiB minus kernel/carve-out memory, so a phone sold as
     * "4 GB" reports ~3.5, "6 GB" ~5.3–5.6, and "8 GB" ~7.2–7.5. Thresholds account for that
     * so a model labelled "6 GB+ RAM" is Recommended on an actual 6 GB phone.
     */
    fun evaluateFit(model: LocalModel, hw: DeviceHardwareInfo): DeviceFit {
        return when (model.tier) {
            ModelTier.LIGHT -> when {
                hw.totalRamGb >= 3.4 -> DeviceFit.RECOMMENDED
                hw.totalRamGb >= 2.8 -> DeviceFit.TIGHT_RAM
                else -> DeviceFit.HIGH_RAM_REQUIRED
            }
            else -> when {
                hw.totalRamGb >= model.minRamGb - REPORTED_RAM_SLACK_GB -> DeviceFit.RECOMMENDED
                hw.totalRamGb >= model.minRamGb - REPORTED_RAM_SLACK_GB - 1.0 -> DeviceFit.TIGHT_RAM
                else -> DeviceFit.HIGH_RAM_REQUIRED
            }
        }
    }

    fun getActiveModelId(): String {
        return prefs.getString(KEY_ACTIVE_MODEL, BUILT_IN_ID) ?: BUILT_IN_ID
    }

    fun setActiveModelId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_MODEL, id).apply()
    }

    fun getAllModels(): List<LocalModel> {
        val list = mutableListOf<LocalModel>()

        val builtInFile = resolveBuiltInFile()
        list.add(
            LocalModel(
                id = BUILT_IN_ID,
                displayName = "Gemma 3 1B (Light)",
                fileName = BUILT_IN_FILE_NAME,
                tier = ModelTier.LIGHT,
                minRamGb = 4.0,
                sizeBytes = builtInFile?.length() ?: DEFAULT_1B_SIZE_BYTES,
                isBuiltIn = true,
                isInstalled = builtInFile != null && builtInFile.exists(),
                filePath = builtInFile?.absolutePath
            )
        )

        for (entry in CURATED_CATALOG) {
            val file = File(modelsDir, entry.fileName)
            val installed = file.exists() && file.length() > MIN_VALID_MODEL_BYTES
            list.add(
                entry.copy(
                    sizeBytes = if (installed) file.length() else entry.sizeBytes,
                    isInstalled = installed,
                    filePath = if (installed) file.absolutePath else null
                )
            )
        }

        val customList = loadCustomMetadata()
        for (custom in customList) {
            // A custom import that shares a file name with the built-in or a catalog model is
            // already listed above; showing it twice would let one Delete remove both.
            if (custom.fileName in RESERVED_FILE_NAMES) continue
            val file = File(modelsDir, custom.fileName)
            if (file.exists()) {
                list.add(
                    custom.copy(
                        sizeBytes = file.length(),
                        minRamGb = estimateMinRamGb(file.length()),
                        isInstalled = true,
                        filePath = file.absolutePath
                    )
                )
            }
        }

        return list
    }

    fun getActiveModel(): LocalModel {
        val all = getAllModels()
        val activeId = getActiveModelId()
        return all.firstOrNull { it.id == activeId && it.isInstalled }
            ?: all.first()
    }

    fun getTotalStorageBytes(): Long {
        val dirBytes = modelsDir.listFiles()
            ?.filterNot { it.name.endsWith(".part") || it.name.endsWith(".tmp") }
            ?.sumOf { it.length() } ?: 0L
        val legacyBytes = if (legacyAdbFile.exists()) legacyAdbFile.length() else 0L
        return dirBytes + legacyBytes
    }

    suspend fun ensureBuiltInExtracted(onProgress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        val target = File(modelsDir, BUILT_IN_FILE_NAME)
        if (target.exists() && target.length() > MIN_VALID_MODEL_BYTES) {
            onProgress(1f)
            return@withContext target
        }

        if (legacyAdbFile.exists() && legacyAdbFile.length() > MIN_VALID_MODEL_BYTES) {
            onProgress(1f)
            return@withContext legacyAdbFile
        }

        val assetExists = try {
            appContext.assets.list("models")?.contains(BUILT_IN_FILE_NAME) == true
        } catch (_: Throwable) {
            false
        }

        if (!assetExists) return@withContext null

        val tempFile = File(modelsDir, "$BUILT_IN_FILE_NAME.tmp")
        try {
            val totalSize = try {
                appContext.assets.openFd(BUNDLED_ASSET_PATH).use { it.length }
            } catch (_: Throwable) {
                DEFAULT_1B_SIZE_BYTES
            }

            appContext.assets.open(BUNDLED_ASSET_PATH).use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        copied += read
                        if (totalSize > 0) {
                            onProgress((copied.toFloat() / totalSize.toFloat()).coerceIn(0f, 0.99f))
                        }
                    }
                    output.flush()
                }
            }
            if (target.exists()) target.delete()
            if (tempFile.renameTo(target)) {
                onProgress(1f)
                target
            } else {
                tempFile.delete()
                null
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    /**
     * Downloads a catalog model into [modelsDir]. Supports resuming: if a previous attempt left a
     * `.part` file (network drop, app closed), the next call continues from where it stopped using
     * an HTTP Range request. Call [discardPartialDownload] when the user explicitly cancels.
     */
    suspend fun downloadModel(
        model: LocalModel,
        onProgress: (Float) -> Unit
    ): Result<LocalModel> = withContext(Dispatchers.IO) {
        val urlString = model.downloadUrl ?: return@withContext modelFailure(ModelErrorReason.NO_URL)

        val target = File(modelsDir, model.fileName)
        val partFile = File(modelsDir, "${model.fileName}.part")
        var resumeFrom = if (partFile.exists()) partFile.length() else 0L

        val stat = StatFs(modelsDir.absolutePath)
        val requiredBytes = (model.sizeBytes - resumeFrom).coerceAtLeast(0L) + STORAGE_SAFETY_BUFFER_BYTES
        if (stat.availableBytes < requiredBytes) {
            return@withContext modelFailure(ModelErrorReason.NOT_ENOUGH_STORAGE)
        }

        var connection: HttpURLConnection? = null
        try {
            var currentUrl = urlString
            var redirects = 0
            var code: Int
            while (true) {
                currentCoroutineContext().ensureActive()
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Palma-Android/1.1")
                    if (resumeFrom > 0L) setRequestProperty("Range", "bytes=$resumeFrom-")
                }
                connection = conn
                code = conn.responseCode
                if (code in REDIRECT_CODES) {
                    val location = conn.getHeaderField("Location")
                        ?: return@withContext modelFailure(ModelErrorReason.HTTP_ERROR, code)
                    conn.disconnect()
                    if (++redirects > MAX_REDIRECTS) {
                        return@withContext modelFailure(ModelErrorReason.HTTP_ERROR, code)
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                break
            }

            if (code == 416) {
                // Our partial file no longer matches the remote file; start clean next time.
                partFile.delete()
                return@withContext modelFailure(ModelErrorReason.INCOMPLETE, code)
            }
            if (code !in 200..299) {
                return@withContext modelFailure(ModelErrorReason.HTTP_ERROR, code)
            }

            val activeConn = connection
            val append = code == 206 && resumeFrom > 0L
            if (!append) resumeFrom = 0L // Server ignored the Range header: restart from zero.

            val remaining = activeConn.contentLengthLong
            val expectedTotal = if (remaining > 0L) resumeFrom + remaining else model.sizeBytes

            activeConn.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = resumeFrom
                    var lastReported = -1
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (expectedTotal > 0L) {
                            val fraction = (downloaded.toDouble() / expectedTotal).coerceIn(0.0, 0.99)
                            val permille = (fraction * 1000).toInt()
                            if (permille != lastReported) { // ~1000 UI updates max instead of ~14k
                                lastReported = permille
                                onProgress(fraction.toFloat())
                            }
                        }
                    }
                    output.flush()
                }
            }

            val finalSize = partFile.length()
            if (finalSize < MIN_VALID_MODEL_BYTES || (remaining > 0L && finalSize != expectedTotal)) {
                // Keep the .part file so the next attempt can resume.
                return@withContext modelFailure(ModelErrorReason.INCOMPLETE)
            }

            if (target.exists()) target.delete()
            if (!partFile.renameTo(target)) {
                partFile.delete()
                return@withContext modelFailure(ModelErrorReason.SAVE_FAILED)
            }

            onProgress(1f)
            Result.success(
                model.copy(
                    sizeBytes = target.length(),
                    isInstalled = true,
                    filePath = target.absolutePath
                )
            )
        } catch (e: CancellationException) {
            throw e // .part is kept; cancelDownload() discards it explicitly.
        } catch (e: IOException) {
            modelFailure(ModelErrorReason.NETWORK, cause = e)
        } catch (e: Throwable) {
            modelFailure(ModelErrorReason.UNKNOWN, cause = e)
        } finally {
            connection?.disconnect()
        }
    }

    fun discardPartialDownload(modelId: String) {
        val entry = CURATED_CATALOG.firstOrNull { it.id == modelId } ?: return
        File(modelsDir, "${entry.fileName}.part").delete()
    }

    suspend fun importCustomModel(
        uri: Uri,
        onProgress: (Float) -> Unit
    ): Result<LocalModel> = withContext(Dispatchers.IO) {
        var temp: File? = null
        try {
            val rawName = queryDisplayName(uri) ?: "custom_model.litertlm"
            if (!rawName.lowercase().endsWith(".litertlm")) {
                return@withContext modelFailure(ModelErrorReason.INVALID_FILE_TYPE)
            }

            val safeFileName = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(modelsDir, safeFileName)
            val tempFile = File(modelsDir, "$safeFileName.tmp").also { temp = it }

            val expectedSize = queryFileSize(uri)
            if (expectedSize > 0L &&
                StatFs(modelsDir.absolutePath).availableBytes < expectedSize + STORAGE_SAFETY_BUFFER_BYTES
            ) {
                return@withContext modelFailure(ModelErrorReason.NOT_ENOUGH_STORAGE)
            }

            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        copied += read
                        if (expectedSize > 0) {
                            onProgress((copied.toFloat() / expectedSize.toFloat()).coerceIn(0f, 0.99f))
                        }
                    }
                    output.flush()
                }
            } ?: return@withContext modelFailure(ModelErrorReason.OPEN_FAILED)

            if (tempFile.length() < MIN_VALID_MODEL_BYTES) {
                tempFile.delete()
                return@withContext modelFailure(ModelErrorReason.FILE_TOO_SMALL)
            }

            if (target.exists()) target.delete()
            if (!tempFile.renameTo(target)) {
                tempFile.delete()
                return@withContext modelFailure(ModelErrorReason.SAVE_FAILED)
            }
            onProgress(1f)

            // Importing a file named like the built-in or a catalog model (e.g. a Gemma 4 file
            // downloaded on a computer) installs that model instead of adding a duplicate entry.
            if (safeFileName in RESERVED_FILE_NAMES) {
                val existing = getAllModels().firstOrNull { it.fileName == safeFileName && it.isInstalled }
                if (existing != null) return@withContext Result.success(existing)
            }

            val cleanDisplayName = rawName.removeSuffix(".litertlm")
                .replace('-', ' ')
                .replace('_', ' ')
                .replaceFirstChar { it.uppercase() }

            val newModel = LocalModel(
                id = "custom_${safeFileName.hashCode()}",
                displayName = cleanDisplayName,
                fileName = safeFileName,
                tier = ModelTier.CUSTOM,
                minRamGb = estimateMinRamGb(target.length()),
                sizeBytes = target.length(),
                isBuiltIn = false,
                isInstalled = true,
                filePath = target.absolutePath
            )

            val updated = loadCustomMetadata().filterNot { it.id == newModel.id } + newModel
            saveCustomMetadata(updated)
            Result.success(newModel)
        } catch (e: CancellationException) {
            temp?.delete()
            throw e
        } catch (e: IOException) {
            temp?.delete()
            modelFailure(ModelErrorReason.SAVE_FAILED, cause = e)
        } catch (e: Throwable) {
            temp?.delete()
            modelFailure(ModelErrorReason.UNKNOWN, cause = e)
        }
    }

    private fun estimateMinRamGb(sizeBytes: Long): Double = when {
        sizeBytes > 2_500_000_000L -> 8.0
        sizeBytes > 1_200_000_000L -> 6.0
        else -> 4.0
    }

    fun deleteModel(modelId: String): Boolean {
        if (modelId == BUILT_IN_ID) return false

        val catalogEntry = CURATED_CATALOG.firstOrNull { it.id == modelId }
        if (catalogEntry != null) {
            val file = File(modelsDir, catalogEntry.fileName)
            val part = File(modelsDir, "${catalogEntry.fileName}.part")
            if (part.exists()) part.delete()
            val deleted = !file.exists() || file.delete()
            if (getActiveModelId() == modelId) setActiveModelId(BUILT_IN_ID)
            return deleted
        }

        val current = loadCustomMetadata()
        val target = current.firstOrNull { it.id == modelId } ?: return false
        val file = File(modelsDir, target.fileName)
        if (file.exists()) file.delete()

        val updated = current.filterNot { it.id == modelId }
        saveCustomMetadata(updated)
        if (getActiveModelId() == modelId) {
            setActiveModelId(BUILT_IN_ID)
        }
        return true
    }

    fun deleteCustomModel(modelId: String): Boolean = deleteModel(modelId)

    private fun resolveBuiltInFile(): File? {
        val extracted = File(modelsDir, BUILT_IN_FILE_NAME)
        if (extracted.exists() && extracted.length() > MIN_VALID_MODEL_BYTES) return extracted
        if (legacyAdbFile.exists() && legacyAdbFile.length() > MIN_VALID_MODEL_BYTES) return legacyAdbFile
        return null
    }

    private fun queryDisplayName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return uri.lastPathSegment
    }

    private fun queryFileSize(uri: Uri): Long {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return -1L
    }

    private fun loadCustomMetadata(): List<LocalModel> {
        val raw = prefs.getString(KEY_CUSTOM_MODELS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<LocalModel>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    LocalModel(
                        id = obj.getString("id"),
                        displayName = obj.getString("displayName"),
                        fileName = obj.getString("fileName"),
                        tier = ModelTier.CUSTOM,
                        minRamGb = obj.optDouble("minRamGb", 6.0),
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        isBuiltIn = false,
                        isInstalled = false,
                        filePath = null
                    )
                )
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveCustomMetadata(models: List<LocalModel>) {
        val arr = JSONArray()
        for (m in models) {
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("displayName", m.displayName)
                    put("fileName", m.fileName)
                    put("minRamGb", m.minRamGb)
                    put("sizeBytes", m.sizeBytes)
                }
            )
        }
        prefs.edit().putString(KEY_CUSTOM_MODELS, arr.toString()).apply()
    }

    companion object {
        const val BUILT_IN_ID = "builtin_gemma3_1b"

        // Ungated, Apache 2.0 LiteRT-LM builds from litert-community on Hugging Face.
        // Verified 2026-12-19: both resolve (302 -> CDN) to HTTP 200 with no auth token and
        // support HTTP Range (206) for resumable downloads. Sizes are the exact Content-Length.
        const val URL_BALANCED_MODEL =
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
        const val URL_STRONG_MODEL =
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"

        private val CURATED_CATALOG = listOf(
            LocalModel(
                id = "catalog_gemma_balanced",
                displayName = "Gemma 4 E2B (6 GB+ RAM)",
                fileName = "gemma-4-E2B-it.litertlm",
                tier = ModelTier.BALANCED,
                minRamGb = 6.0,
                sizeBytes = 2_481_831_936L,
                isBuiltIn = false,
                isInstalled = false,
                filePath = null,
                downloadUrl = URL_BALANCED_MODEL
            ),
            LocalModel(
                id = "catalog_gemma_strong",
                displayName = "Gemma 4 E4B (8 GB+ RAM)",
                fileName = "gemma-4-E4B-it.litertlm",
                tier = ModelTier.STRONG,
                minRamGb = 8.0,
                sizeBytes = 3_486_040_064L,
                isBuiltIn = false,
                isInstalled = false,
                filePath = null,
                downloadUrl = URL_STRONG_MODEL
            )
        )

        private const val BUILT_IN_FILE_NAME = "gemma3-1b-it-int4.litertlm"
        private const val BUNDLED_ASSET_PATH = "models/$BUILT_IN_FILE_NAME"
        private const val DEFAULT_1B_SIZE_BYTES = 584_417_280L
        private const val MIN_VALID_MODEL_BYTES = 10_000_000L
        private const val STORAGE_SAFETY_BUFFER_BYTES = 150_000_000L
        // Legacy file name from the AlmanoOS era. Renaming it would reset existing users' model choice.
        private const val PREFS_NAME = "almano_model_prefs"
        private const val KEY_ACTIVE_MODEL = "active_model_id"
        private const val KEY_CUSTOM_MODELS = "custom_models_json"
        private const val REPORTED_RAM_SLACK_GB = 0.8
        private const val MAX_REDIRECTS = 6
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val RESERVED_FILE_NAMES: Set<String> =
            CURATED_CATALOG.map { it.fileName }.toSet() + BUILT_IN_FILE_NAME
    }
}
