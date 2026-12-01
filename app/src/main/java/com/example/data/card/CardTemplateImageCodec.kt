package com.example.data.card

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.util.Base64
import androidx.annotation.Keep
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

@Keep
enum class TemplateImageKind(val fileSuffix: String, val maxDimPx: Int, val maxBytes: Int) {
    BACKGROUND("bg", CardTemplateImageCodec.MAX_BACKGROUND_DIM_PX, CardTemplateImageCodec.MAX_BACKGROUND_BYTES),
    LOGO("logo", CardTemplateImageCodec.MAX_LOGO_DIM_PX, CardTemplateImageCodec.MAX_LOGO_BYTES)
}

@Keep
data class EncodedTemplateImage(
    val base64: String,
    val rawByteSize: Int,
    val widthPx: Int,
    val heightPx: Int,
    val formatLabel: String = "WEBP"
)

/**
 * Smart WebP Image Compression & Local Materialization Codec for Card Studio Templates.
 *
 * Guarantees Firestore document safety (< 500 KB total payload, well under 1 MiB limit)
 * with ZERO external libraries (pure Android SDK Bitmap + WebP encoder).
 */
object CardTemplateImageCodec {

    const val MAX_BACKGROUND_DIM_PX = 1280
    const val MAX_BACKGROUND_BYTES = 260 * 1024 // ~347 KB Base64
    const val MAX_LOGO_DIM_PX = 512
    const val MAX_LOGO_BYTES = 60 * 1024        // ~80 KB Base64
    const val MAX_TOTAL_DOCUMENT_BASE64_CHARS = 580_000

    private val BG_QUALITY_LADDER = intArrayOf(78, 70, 62, 54, 44, 34)
    private val LOGO_QUALITY_LADDER = intArrayOf(86, 76, 66, 56, 46)

    /**
     * Compresses a template background file into a size-bounded WebP Base64 payload (<= 260 KB).
     */
    fun compressBackgroundToWebpBase64(sourceFile: File): EncodedTemplateImage? =
        compressFileToWebpBase64(
            sourceFile = sourceFile,
            maxDimPx = MAX_BACKGROUND_DIM_PX,
            maxBytes = MAX_BACKGROUND_BYTES,
            qualitySteps = BG_QUALITY_LADDER
        )

    /**
     * Compresses a template logo file into a size-bounded WebP Base64 payload (<= 60 KB),
     * preserving alpha transparency.
     */
    fun compressLogoToWebpBase64(sourceFile: File): EncodedTemplateImage? =
        compressFileToWebpBase64(
            sourceFile = sourceFile,
            maxDimPx = MAX_LOGO_DIM_PX,
            maxBytes = MAX_LOGO_BYTES,
            qualitySteps = LOGO_QUALITY_LADDER
        )

    /**
     * Imports a user-selected Photo Picker URI into local offline storage (`filesDir/card_templates/`)
     * already resized & encoded as crisp WebP so offline rendering and cloud sync are both fast.
     */
    fun savePickedImageLocally(
        context: Context,
        uri: Uri,
        templateId: String,
        kind: TemplateImageKind
    ): File? {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            if (rawBytes.isEmpty()) return null
            val decoded = decodeDownsampledFromBytes(rawBytes, kind.maxDimPx) ?: return null
            try {
                val qualitySteps = if (kind == TemplateImageKind.LOGO) LOGO_QUALITY_LADDER else BG_QUALITY_LADDER
                val webpBytes = compressBitmapToWebpBytes(
                    bitmap = decoded,
                    maxDimPx = kind.maxDimPx,
                    maxBytes = kind.maxBytes,
                    qualitySteps = qualitySteps
                ) ?: return null

                val destDir = File(context.filesDir, "card_templates").apply { mkdirs() }
                val destFile = File(destDir, "template_${sanitizeId(templateId)}_${kind.fileSuffix}.webp")
                writeBytesAtomically(destFile, webpBytes)
                destFile
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Materializes a Base64-encoded image string back into a local file atomically.
     */
    fun materializeBase64ToFile(base64: String?, destFile: File): File? {
        if (base64.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty()) return null
            destFile.parentFile?.mkdirs()
            writeBytesAtomically(destFile, bytes)
            destFile
        } catch (_: Exception) {
            null
        }
    }

    fun compressFileToWebpBase64(
        sourceFile: File,
        maxDimPx: Int,
        maxBytes: Int,
        qualitySteps: IntArray
    ): EncodedTemplateImage? {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
        val decoded = decodeDownsampledFromFile(sourceFile, maxDimPx) ?: return null
        return try {
            val compressed = compressBitmapToWebpBytes(
                bitmap = decoded,
                maxDimPx = maxDimPx,
                maxBytes = maxBytes,
                qualitySteps = qualitySteps
            ) ?: return null
            val b64 = Base64.encodeToString(compressed, Base64.NO_WRAP)
            EncodedTemplateImage(
                base64 = b64,
                rawByteSize = compressed.size,
                widthPx = decoded.width,
                heightPx = decoded.height
            )
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    /**
     * Adaptively scales and WebP-compresses [bitmap] until it strictly fits within [maxBytes].
     */
    fun compressBitmapToWebpBytes(
        bitmap: Bitmap,
        maxDimPx: Int,
        maxBytes: Int,
        qualitySteps: IntArray = BG_QUALITY_LADDER
    ): ByteArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null

        val format = resolveWebpCompressFormat()
        val dimCandidates = listOf(
            maxDimPx,
            (maxDimPx * 0.75f).roundToInt().coerceAtLeast(160),
            (maxDimPx * 0.55f).roundToInt().coerceAtLeast(120)
        ).distinct()

        var bestCandidate: ByteArray? = null
        for (dimLimit in dimCandidates) {
            val scaled = scaleBitmapIfNeeded(bitmap, dimLimit)
            try {
                for (quality in qualitySteps) {
                    val out = ByteArrayOutputStream()
                    val ok = scaled.compress(format, quality, out)
                    if (!ok) continue
                    val bytes = out.toByteArray()
                    if (bestCandidate == null || bytes.size < bestCandidate.size) {
                        bestCandidate = bytes
                    }
                    if (bytes.size <= maxBytes) {
                        return bytes
                    }
                }
            } finally {
                if (scaled !== bitmap && !scaled.isRecycled) {
                    scaled.recycle()
                }
            }
        }
        return bestCandidate?.takeIf { it.size <= maxBytes }
    }

    @Suppress("DEPRECATION")
    private fun resolveWebpCompressFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

    private fun scaleBitmapIfNeeded(bitmap: Bitmap, maxDimPx: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxDimPx) return bitmap
        val ratio = maxDimPx.toFloat() / longest.toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun decodeDownsampledFromFile(file: File, maxDimPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeDownsampledFromBytes(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDimPx: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        val longest = maxOf(width, height)
        while ((longest / (sample * 2)) >= maxDimPx) {
            sample *= 2
        }
        return sample
    }

    private fun writeBytesAtomically(file: File, bytes: ByteArray) {
        val atomicFile = AtomicFile(file)
        val out = atomicFile.startWrite()
        try {
            out.write(bytes)
            atomicFile.finishWrite(out)
        } catch (e: Exception) {
            atomicFile.failWrite(out)
            throw e
        }
    }

    internal fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifBlank { "tpl" }
}
