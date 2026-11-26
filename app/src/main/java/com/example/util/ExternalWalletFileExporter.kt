package com.example.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.card.CardBatch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExternalWalletExportFormat(
    val extension: String,
    val mimeType: String,
    val labelAr: String
) {
    CSV(
        extension = "csv",
        mimeType = "text/csv",
        labelAr = "ملف CSV (UTF-8 BOM لـ Excel والمحافظ)"
    ),
    TXT(
        extension = "txt",
        mimeType = "text/plain",
        labelAr = "ملف TXT (كود واحد في كل سطر)"
    )
}

/**
 * Zero-external-library exporter for External Digital Wallets & Electronic Payment Platforms.
 *
 * Produces:
 * - Standard UTF-8 BOM CSV with columns:
 *   `Voucher_Code,Password,Profile,Price,Batch_ID,Created_At`
 * - Standard UTF-8 TXT with one voucher code per line.
 *
 * Supports dual delivery:
 * 1. Save directly to device storage via Storage Access Framework (`ACTION_CREATE_DOCUMENT`).
 * 2. Instant sharing via Android Sharesheet + `FileProvider` (stored under `cacheDir/exports/`).
 */
object ExternalWalletFileExporter {

    val UTF8_BOM: ByteArray = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    const val CSV_HEADER: String = "Voucher_Code,Password,Profile,Price,Batch_ID,Created_At"

    fun formatBatchShortId(batch: CardBatch): String {
        val shortUuid = batch.id.replace("-", "").take(8).uppercase(Locale.US).ifBlank { "BATCH" }
        return "B${batch.batchNumber}-$shortUuid"
    }

    /**
     * Builds RFC-4180 compliant CSV bytes starting with a UTF-8 BOM (`EF BB BF`)
     * so Arabic characters render cleanly in Microsoft Excel and external wallet portals.
     */
    fun buildCsvBytes(batch: CardBatch): ByteArray {
        val createdAtStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(batch.createdAt))
        val batchShortId = formatBatchShortId(batch)
        val fallbackPrice = batch.templateSnapshot.priceText

        val sb = StringBuilder(batch.cards.size * 64 + 96)
        sb.append(CSV_HEADER).append("\r\n")

        for (card in batch.cards) {
            val price = card.priceText.ifBlank { fallbackPrice }
            sb.append(escapeCsvField(card.username)).append(',')
                .append(escapeCsvField(card.password)).append(',')
                .append(escapeCsvField(batch.profileName)).append(',')
                .append(escapeCsvField(price)).append(',')
                .append(escapeCsvField(batchShortId)).append(',')
                .append(escapeCsvField(createdAtStr))
                .append("\r\n")
        }

        val payloadBytes = sb.toString().toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream(UTF8_BOM.size + payloadBytes.size).apply {
            write(UTF8_BOM)
            write(payloadBytes)
        }.toByteArray()
    }

    /**
     * Builds UTF-8 TXT bytes containing exactly one voucher code per line.
     */
    fun buildTxtBytes(batch: CardBatch): ByteArray {
        val content = batch.cards.joinToString(separator = "\r\n") { it.username }
        return content.toByteArray(Charsets.UTF_8)
    }

    fun buildExportBytes(batch: CardBatch, format: ExternalWalletExportFormat): ByteArray {
        return when (format) {
            ExternalWalletExportFormat.CSV -> buildCsvBytes(batch)
            ExternalWalletExportFormat.TXT -> buildTxtBytes(batch)
        }
    }

    /**
     * Generates a clean ASCII filename suitable for SAF `CreateDocument` and Sharesheet attachments.
     */
    fun suggestedFileName(batch: CardBatch, format: ExternalWalletExportFormat): String {
        val safeProfile = batch.profileName
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .trim('_')
            .take(28)
            .ifBlank { "default" }
        return "SamMikrotik_Batch_${batch.batchNumber}_${safeProfile}.${format.extension}"
    }

    /**
     * Writes the exported bytes to a user-selected SAF destination URI (`ACTION_CREATE_DOCUMENT`).
     */
    fun writeToUri(context: Context, uri: Uri, bytes: ByteArray): Result<Unit> {
        return runCatching {
            val stream = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
                ?: error("تعذر فتح مسار الحفظ المحدد")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
        }
    }

    /**
     * Persists an export file inside `cacheDir/exports/` (registered in `file_paths.xml` as `shared_exports`).
     */
    fun createShareableFile(
        context: Context,
        batch: CardBatch,
        format: ExternalWalletExportFormat
    ): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, suggestedFileName(batch, format))
        val bytes = buildExportBytes(batch, format)
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.flush()
        }
        return file
    }

    /**
     * Creates the file in `cacheDir/exports/` and opens Android's Sharesheet via `FileProvider`.
     */
    fun shareExportFile(
        context: Context,
        batch: CardBatch,
        format: ExternalWalletExportFormat
    ): Result<File> {
        return runCatching {
            val file = createShareableFile(context, batch, format)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val formatLabel = if (format == ExternalWalletExportFormat.CSV) "CSV" else "TXT"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_SUBJECT,
                    "كروت محفظة خارجية ($formatLabel) - دفعة #${batch.batchNumber}"
                )
                putExtra(
                    Intent.EXTRA_TEXT,
                    "ملف كروت دفعة #${batch.batchNumber} (${batch.cardCount} كرت • بروفايل: ${batch.profileName}) جاهز للرفع إلى المحفظة الخارجية."
                )
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "مشاركة ملف المحفظة الخارجية ($formatLabel)").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            file
        }
    }

    internal fun escapeCsvField(raw: String): String {
        val needsQuotes = raw.any { it == ',' || it == '"' || it == '\r' || it == '\n' }
        return if (!needsQuotes) {
            raw
        } else {
            "\"${raw.replace("\"", "\"\"")}\""
        }
    }
}
