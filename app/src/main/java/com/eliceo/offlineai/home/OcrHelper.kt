package com.eliceo.offlineai.home

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OCR ran fine but the photo had no readable text (vs. a real failure). */
class OcrNoTextException : Exception("No readable text found in that photo.")

object OcrHelper {

    fun createTempScanFile(context: Context): Pair<Uri, File> {
        val dir = File(context.cacheDir, "ocr_scans").apply {
            if (!exists()) mkdirs()
        }
        // Drop leftovers from camera sessions that never returned (process killed, etc.).
        val cutoff = System.currentTimeMillis() - STALE_SCAN_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val file = File(dir, "scan_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return uri to file
    }

    suspend fun extractText(
        context: Context,
        uri: Uri,
        tempFileToDelete: File? = null
    ): Result<String> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val image = InputImage.fromFilePath(context, uri)
            val rawText = suspendCancellableCoroutine<String> { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { visionText ->
                        if (cont.isActive) cont.resume(visionText.text)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
                    .addOnCanceledListener {
                        cont.cancel()
                    }
            }

            val cleaned = rawText
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .trim()

            if (cleaned.isEmpty()) {
                Result.failure(OcrNoTextException())
            } else {
                Result.success(cleaned)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            try {
                recognizer.close()
            } catch (_: Throwable) {
            }
            try {
                tempFileToDelete?.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private const val STALE_SCAN_MS = 60 * 60 * 1000L
}
