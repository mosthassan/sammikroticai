package com.example.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Zero-permission exporter for full MikroTik RouterOS text configuration scripts (`.rsc`):
 * - Clean ASCII filename builder (`SamMikrotik_<identity>_yyyyMMdd_HHmm.rsc`)
 * - Storage Access Framework (SAF) `CreateDocument` writer (`BufferedOutputStream`, UTF-8, `Dispatchers.IO`)
 * - `cacheDir/scripts` staging writer with automatic pruning (keeps latest 3 files)
 * - Android 12+ compliant `FileProvider` share sheet (`ClipData.newRawUri` + `FLAG_GRANT_READ_URI_PERMISSION`)
 */
object RouterRscFileExporter {

    private const val SCRIPTS_CACHE_DIR = "scripts"
    private const val DEFAULT_KEEP_LATEST_FILES = 3

    /**
     * Produces a clean, filesystem-safe ASCII filename such as
     * `SamMikrotik_CoreRouter_20270101_1900.rsc`.
     */
    fun buildSuggestedFileName(
        identity: String,
        timestampEpochMs: Long = System.currentTimeMillis()
    ): String {
        val sanitizedIdentity = identity
            .trim()
            .replace(Regex("[^A-Za-z0-9_-]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(36)
            .ifBlank { "Router" }

        val sdf = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val stamp = sdf.format(Date(timestampEpochMs))
        return "SamMikrotik_${sanitizedIdentity}_$stamp.rsc"
    }

    /**
     * Writes UTF-8 `.rsc` script content directly to a user-selected SAF URI
     * without requiring any storage permission.
     *
     * Returns the exact number of UTF-8 bytes written.
     */
    suspend fun writeToSafUri(
        context: Context,
        uri: Uri,
        rscContent: String
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = rscContent.toByteArray(Charsets.UTF_8)
            val outStream = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("تعذر فتح مسار الحفظ المحدد على الجهاز.")
            BufferedOutputStream(outStream).use { bos ->
                bos.write(bytes)
                bos.flush()
            }
            bytes.size.toLong()
        }
    }

    /**
     * Writes the `.rsc` script into `cacheDir/scripts` (already mapped in `res/xml/file_paths.xml`
     * and cleaned by `TenantIsolationManager`) and automatically prunes older cached `.rsc` files
     * so at most [keepLatest] files remain.
     */
    fun createCacheShareFile(
        context: Context,
        fileName: String,
        rscContent: String,
        keepLatest: Int = DEFAULT_KEEP_LATEST_FILES
    ): Result<File> = runCatching {
        val safeName = sanitizeOutputFileName(fileName)
        val scriptsDir = File(context.cacheDir, SCRIPTS_CACHE_DIR).apply {
            if (!exists()) mkdirs()
        }
        val targetFile = File(scriptsDir, safeName)
        val bytes = rscContent.toByteArray(Charsets.UTF_8)
        BufferedOutputStream(FileOutputStream(targetFile)).use { bos ->
            bos.write(bytes)
            bos.flush()
        }
        pruneOldShareFiles(scriptsDir = scriptsDir, keepLatest = keepLatest.coerceAtLeast(1), protectFile = targetFile)
        targetFile
    }

    /**
     * Launches the Android system share sheet (WhatsApp, Telegram, Drive, Email, Files, etc.)
     * attaching [file] via `FileProvider` with Android 12+ `ClipData.newRawUri` and read grant.
     */
    fun shareRscFile(
        context: Context,
        file: File,
        routerIdentity: String
    ): Result<Unit> = runCatching {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, file)
        val displayIdentity = routerIdentity.trim().ifBlank { "MikroTik" }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, "نسخة إعدادات MikroTik ($displayIdentity) - ${file.name}")
            putExtra(Intent.EXTRA_TEXT, "نسخة نصية كاملة لإعدادات راوتر MikroTik ($displayIdentity) بصيغة .rsc عبر SamMikrotik.")
            clipData = ClipData.newRawUri(file.name, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "مشاركة نسخة الراوتر (${file.name})").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    private fun sanitizeOutputFileName(raw: String): String {
        val base = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifBlank { "SamMikrotik_Router_export.rsc" }
        return if (base.endsWith(".rsc", ignoreCase = true)) base else "$base.rsc"
    }

    private fun pruneOldShareFiles(scriptsDir: File, keepLatest: Int, protectFile: File) {
        runCatching {
            val rscFiles = scriptsDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".rsc", ignoreCase = true) }
                ?.sortedWith(
                    compareByDescending<File> { it.absolutePath == protectFile.absolutePath }
                        .thenByDescending { it.lastModified() }
                        .thenByDescending { it.name }
                )
                ?: return@runCatching
            if (rscFiles.size > keepLatest) {
                rscFiles.drop(keepLatest).forEach { candidate ->
                    if (candidate.absolutePath != protectFile.absolutePath) {
                        candidate.delete()
                    }
                }
            }
        }
    }
}
