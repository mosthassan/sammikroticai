package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Hardened, single-pass image codec for manual payment receipts.
 *
 * Key guarantees:
 * 1. Single-pass read: copies the picked [Uri] into `cacheDir/receipt_staging/` ONCE on
 *    [Dispatchers.IO] so temporary Photo Picker / SAF URI grants never expire or fail on a
 *    second `openInputStream()` call.
 * 2. Modern format & EXIF rotation support: uses [ImageDecoder] (API 28+) with
 *    `ALLOCATOR_SOFTWARE` and `setTargetSize` for HEIC/HEIF/WebP/PNG/JPEG/HDR, falling back
 *    to [BitmapFactory] on older APIs.
 * 3. Guaranteed Firestore-safe payload size: progressively downscales (`960 -> 720 -> 540`)
 *    and adjusts JPEG quality (`78 -> 30`) so raw JPEG bytes stay strictly below [MAX_JPEG_BYTES]
 *    (150 KB, ~200 KB Base64 — far below Firestore's 1 MiB document limit).
 */
object ReceiptImageCodec {

    private const val STAGING_DIR_NAME = "receipt_staging"
    private const val MAX_STAGED_SOURCE_BYTES = 25 * 1024 * 1024 // 25 MB safety cap
    const val MAX_JPEG_BYTES = 150 * 1024 // 150 KB raw JPEG (~200 KB Base64)
    private val DIMENSION_STEPS = intArrayOf(960, 720, 540, 420)

    /**
     * Copies [uri] in a single streaming pass into an app-private staged cache file so that
     * subsequent preview decoding and upload compression never touch the external [Uri] again.
     */
    suspend fun stageUriToCache(context: Context, uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        try {
            val stagingDir = File(context.cacheDir, STAGING_DIR_NAME).apply { mkdirs() }
            cleanupOldStagedFiles(stagingDir)

            val stagedFile = File(stagingDir, "receipt_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.img")
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    IOException("تعذر الوصول إلى الصورة المختارة. جرّب اختيار الصورة مرة أخرى من المعرض أو الملفات.")
                )

            var totalBytes = 0L
            inputStream.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_STAGED_SOURCE_BYTES) {
                            stagedFile.delete()
                            return@withContext Result.failure(
                                IllegalArgumentException("حجم الصورة المختارة كبير جداً (يتجاوز 25 ميجابايت). اختر صورة أصغر أو لقطة شاشة للإيصال.")
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }

            if (totalBytes <= 0L || !stagedFile.exists()) {
                stagedFile.delete()
                return@withContext Result.failure(
                    IOException("الملف المختار فارغ أو تعذر قراءته. يرجى اختيار صورة صالحة لإيصال التحويل.")
                )
            }

            // Verify image file signature (JPEG/PNG/WebP/GIF/BMP/HEIC/HEIF/AVIF/TIFF) & header decode
            if (!hasSupportedImageSignature(stagedFile)) {
                stagedFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("صيغة الملف غير مدعومة أو الملف ليس صورة صالحة. يُرجى اختيار صورة JPG أو PNG أو لقطة شاشة.")
                )
            }
            val quickCheck = decodeBitmapFromFile(stagedFile, maxDimension = 320)
            if (quickCheck == null) {
                stagedFile.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("صيغة الصورة غير مدعومة أو الملف تالف. يُرجى اختيار صورة JPG أو PNG أو لقطة شاشة.")
                )
            }
            quickCheck.recycle()

            Result.success(stagedFile)
        } catch (e: SecurityException) {
            Result.failure(
                SecurityException("انتهت صلاحية الوصول للصورة المختارة. أعد اختيار صورة الإيصال مرة أخرى.", e)
            )
        } catch (e: Throwable) {
            Result.failure(
                IOException("تعذر تجهيز صورة الإيصال: ${e.message ?: "خطأ غير متوقع"}", e)
            )
        }
    }

    /**
     * Decodes a lightweight preview [Bitmap] from a previously staged file on [Dispatchers.IO].
     */
    suspend fun decodeStagedPreview(
        filePath: String?,
        maxDimension: Int = 640
    ): Bitmap? = withContext(Dispatchers.IO) {
        val path = filePath?.trim().orEmpty()
        if (path.isBlank()) return@withContext null
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) return@withContext null
        runCatching { decodeBitmapFromFile(file, maxDimension = maxDimension) }.getOrNull()
    }

    /**
     * Encodes a previously staged cache [File] to a Firestore-safe Base64 JPEG string (< 150 KB raw).
     */
    suspend fun encodeStagedFileToBase64(stagedFile: File): Result<String> = withContext(Dispatchers.IO) {
        if (!stagedFile.exists() || stagedFile.length() <= 0L) {
            return@withContext Result.failure(
                IOException("لم يتم العثور على صورة الإيصال المؤقتة. أعد اختيار الصورة قبل الإرسال.")
            )
        }
        try {
            val bytes = compressFileToBoundedJpeg(stagedFile)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("تعذر قراءة أو ضغط صورة الإيصال. اختر صورة أوضح بصيغة JPG أو PNG.")
                )
            if (bytes.size > MAX_JPEG_BYTES) {
                return@withContext Result.failure(
                    IllegalArgumentException("حجم صورة الإيصال ما زال كبيراً بعد الضغط (${bytes.size / 1024} KB). جرّب لقطة شاشة للإيصال.")
                )
            }
            Result.success(Base64.encodeToString(bytes, Base64.NO_WRAP))
        } catch (e: Throwable) {
            Result.failure(
                IOException("تعذر ضغط صورة الإيصال: ${e.message ?: "خطأ غير متوقع"}", e)
            )
        }
    }

    /**
     * Convenience wrapper that reads [uri] in a single pass via [stageUriToCache] and then
     * compresses the staged copy on [Dispatchers.IO], deleting the temporary file afterwards.
     */
    suspend fun encodeUriToBase64Suspend(context: Context, uri: Uri): Result<String> {
        val stagedResult = stageUriToCache(context, uri)
        val stagedFile = stagedResult.getOrElse { return Result.failure(it) }
        return try {
            encodeStagedFileToBase64(stagedFile)
        } finally {
            runCatching { stagedFile.delete() }
        }
    }

    /**
     * Synchronous single-pass helper kept for backward compatibility with existing callers/tests.
     * Reads [uri] once into memory and compresses to JPEG strictly < [MAX_JPEG_BYTES].
     */
    fun encodeUriToBase64(context: Context, uri: Uri): Result<String> {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_STAGED_SOURCE_BYTES) {
                        return Result.failure(
                            IllegalArgumentException("حجم الصورة المختارة كبير جداً (يتجاوز 25 ميجابايت).")
                        )
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return Result.failure(
                IOException("تعذر قراءة ملف الصورة المختار. يرجى إعادة اختيار صورة الإيصال.")
            )

            if (rawBytes.isEmpty()) {
                return Result.failure(IOException("ملف الصورة المختار فارغ."))
            }

            val tempFile = File.createTempFile("receipt_sync_", ".img", context.cacheDir)
            try {
                tempFile.writeBytes(rawBytes)
                val jpegBytes = compressFileToBoundedJpeg(tempFile)
                    ?: return Result.failure(
                        IllegalArgumentException("صيغة الصورة غير مدعومة أو تعذر فك تشفيرها.")
                    )
                if (jpegBytes.size > MAX_JPEG_BYTES) {
                    return Result.failure(
                        IllegalArgumentException("تعذر ضغط صورة الإيصال إلى الحجم المسموح (150 كيلوبايت).")
                    )
                }
                Result.success(Base64.encodeToString(jpegBytes, Base64.NO_WRAP))
            } finally {
                runCatching { tempFile.delete() }
            }
        } catch (e: Throwable) {
            Result.failure(
                IOException("تعذر معالجة صورة الإيصال: ${e.message ?: "خطأ غير متوقع"}", e)
            )
        }
    }

    /**
     * Decodes a stored Base64 receipt payload safely into a [Bitmap] for admin preview.
     */
    fun decodeBase64ToBitmap(base64: String?): Bitmap? {
        if (base64.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(base64.trim(), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Deletes a staged receipt file after upload succeeds or the sheet is dismissed.
     */
    fun deleteStagedFile(filePath: String?) {
        val path = filePath?.trim().orEmpty()
        if (path.isBlank()) return
        runCatching {
            val f = File(path)
            if (f.exists() && f.parentFile?.name == STAGING_DIR_NAME) {
                f.delete()
            }
        }
    }

    private fun compressFileToBoundedJpeg(sourceFile: File): ByteArray? {
        var bestBytes: ByteArray? = null
        for (maxDim in DIMENSION_STEPS) {
            val decoded = decodeBitmapFromFile(sourceFile, maxDimension = maxDim) ?: continue
            val bitmap = ensureSoftwareRgbBitmap(decoded)
            if (bitmap !== decoded) {
                decoded.recycle()
            }
            try {
                var quality = 78
                val out = ByteArrayOutputStream()
                while (quality >= 30) {
                    out.reset()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    val candidate = out.toByteArray()
                    bestBytes = candidate
                    if (candidate.size <= MAX_JPEG_BYTES) {
                        return candidate
                    }
                    quality -= 10
                }
            } finally {
                bitmap.recycle()
            }
        }
        return bestBytes
    }

    private fun decodeBitmapFromFile(file: File, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decodedViaImageDecoder = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width.coerceAtLeast(1)
                    val srcH = info.size.height.coerceAtLeast(1)
                    val maxSide = maxOf(srcW, srcH)
                    if (maxSide > maxDimension) {
                        val scale = maxDimension.toFloat() / maxSide.toFloat()
                        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
                        val dstH = (srcH * scale).toInt().coerceAtLeast(1)
                        decoder.setTargetSize(dstW, dstH)
                    }
                }
            }.getOrNull()
            if (decodedViaImageDecoder != null) {
                return decodedViaImageDecoder
            }
        }

        return decodeWithBitmapFactory(file, maxDimension)
    }

    private fun decodeWithBitmapFactory(file: File, maxDimension: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while (rawW / (sampleSize * 2) >= maxDimension || rawH / (sampleSize * 2) >= maxDimension) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val maxSide = maxOf(sampled.width, sampled.height)
        if (maxSide <= maxDimension) {
            return sampled
        }
        val ratio = maxDimension.toFloat() / maxSide.toFloat()
        val dstW = (sampled.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (sampled.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(sampled, dstW, dstH, true)
        if (scaled !== sampled) {
            sampled.recycle()
        }
        return scaled
    }

    private fun ensureSoftwareRgbBitmap(bitmap: Bitmap): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            return bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        }
        return bitmap
    }

    private fun hasSupportedImageSignature(file: File): Boolean {
        val header = ByteArray(16)
        val read = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(-1)
        if (read < 4) return false

        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF

        // JPEG: FF D8 FF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
        // PNG: 89 50 4E 47
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true
        // GIF: GIF8
        if (b0 == 'G'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == '8'.code) return true
        // BMP: BM
        if (b0 == 'B'.code && b1 == 'M'.code) return true
        // TIFF: II*\0 or MM\0*
        if ((b0 == 0x49 && b1 == 0x49 && b2 == 0x2A && b3 == 0x00) ||
            (b0 == 0x4D && b1 == 0x4D && b2 == 0x00 && b3 == 0x2A)
        ) return true
        // WebP: RIFF....WEBP
        if (read >= 12 &&
            b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code &&
            header[8].toInt() == 'W'.code && header[9].toInt() == 'E'.code &&
            header[10].toInt() == 'B'.code && header[11].toInt() == 'P'.code
        ) return true
        // HEIC / HEIF / AVIF ISO BMFF: ....ftyp
        if (read >= 12 &&
            header[4].toInt() == 'f'.code && header[5].toInt() == 't'.code &&
            header[6].toInt() == 'y'.code && header[7].toInt() == 'p'.code
        ) return true

        return false
    }

    private fun cleanupOldStagedFiles(stagingDir: File) {
        val cutoff = System.currentTimeMillis() - 6 * 60 * 60 * 1000L // 6 hours
        runCatching {
            stagingDir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) {
                    f.delete()
                }
            }
        }
    }
}
