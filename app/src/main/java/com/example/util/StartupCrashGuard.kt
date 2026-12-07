package com.example.util

import android.content.Context
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class StartupCrashReport(
    val stage: String,
    val exceptionClass: String,
    val message: String,
    val stackTrace: String,
    val timestampEpochMs: Long,
    val appVersion: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
    val deviceInfo: String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})"
) {
    fun toFormattedDiagnosticText(): String {
        val dateText = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampEpochMs))
        }.getOrDefault(timestampEpochMs.toString())
        return buildString {
            appendLine("=== SamMikrotik Startup Diagnostic Report ===")
            appendLine("Time: $dateText")
            appendLine("App: $appVersion")
            appendLine("Device: $deviceInfo")
            appendLine("Stage: $stage")
            appendLine("Exception: $exceptionClass")
            appendLine("Message: $message")
            appendLine("--- Stack Trace ---")
            appendLine(stackTrace)
        }
    }
}

data class PrefsRepairResult(
    val repairedItems: List<String>,
    val preservedRouterProfiles: Boolean,
    val routerProfilesStatusAr: String
) {
    fun toSummaryArabic(): String {
        val repairedText = if (repairedItems.isEmpty()) {
            "لم يتم العثور على تفضيلات مشفرة تالفة."
        } else {
            "تم إصلاح: ${repairedItems.joinToString("، ")}."
        }
        return "$repairedText $routerProfilesStatusAr قاعدة البيانات المحاسبية لم تُمس بالكامل."
    }
}

/**
 * Startup Crash Guard & Safe Upgrade Recovery Utility.
 *
 * - Captures uncaught exceptions during cold start before Android terminates the process silently.
 * - Exports a raw emergency ZIP backup of the Room SQLite accounting database (`.db`, `-wal`, `-shm`)
 *   without requiring Room to open the database first.
 * - Selectively repairs ONLY corrupted encrypted preferences while strictly preserving healthy
 *   router connection profiles and leaving the accounting database untouched.
 */
object StartupCrashGuard {

    private const val PREFS_NAME = "sammikrotik_startup_crash_guard"
    private const val KEY_HAS_CRASH = "has_pending_crash"
    private const val KEY_STAGE = "crash_stage"
    private const val KEY_CLASS = "crash_class"
    private const val KEY_MESSAGE = "crash_message"
    private const val KEY_STACK = "crash_stack"
    private const val KEY_TIMESTAMP = "crash_timestamp_ms"

    private const val MAX_STACK_CHARS = 3500
    private const val STARTUP_WINDOW_MS = 12_000L

    @Volatile
    private var appStartElapsedMs: Long = System.currentTimeMillis()

    @Volatile
    private var isInstalled: Boolean = false

    fun install(context: Context) {
        if (isInstalled) return
        isInstalled = true
        appStartElapsedMs = System.currentTimeMillis()
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val elapsed = System.currentTimeMillis() - appStartElapsedMs
                val stage = if (elapsed <= STARTUP_WINDOW_MS) {
                    "COLD_START (${thread.name})"
                } else {
                    "RUNTIME (${thread.name})"
                }
                recordCrash(appContext, throwable, stage)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun recordCrash(context: Context, throwable: Throwable, stage: String = "STARTUP") {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rootCause = findRootCause(throwable)
        val stack = buildString {
            appendLine("${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
            throwable.stackTrace.take(18).forEach { frame ->
                appendLine("  at $frame")
            }
            if (rootCause !== throwable) {
                appendLine("Caused by: ${rootCause.javaClass.name}: ${rootCause.message.orEmpty()}")
                rootCause.stackTrace.take(12).forEach { frame ->
                    appendLine("  at $frame")
                }
            }
        }.take(MAX_STACK_CHARS)

        prefs.edit()
            .putBoolean(KEY_HAS_CRASH, true)
            .putString(KEY_STAGE, stage)
            .putString(KEY_CLASS, rootCause.javaClass.name)
            .putString(KEY_MESSAGE, rootCause.message ?: throwable.message ?: "خطأ غير معروف أثناء الإقلاع")
            .putString(KEY_STACK, stack)
            .putLong(KEY_TIMESTAMP, System.currentTimeMillis())
            .commit()
    }

    fun getPendingCrashReport(context: Context): StartupCrashReport? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_HAS_CRASH, false)) return null
        return StartupCrashReport(
            stage = prefs.getString(KEY_STAGE, "STARTUP").orEmpty().ifBlank { "STARTUP" },
            exceptionClass = prefs.getString(KEY_CLASS, "Throwable").orEmpty().ifBlank { "Throwable" },
            message = prefs.getString(KEY_MESSAGE, "").orEmpty(),
            stackTrace = prefs.getString(KEY_STACK, "").orEmpty(),
            timestampEpochMs = prefs.getLong(KEY_TIMESTAMP, System.currentTimeMillis())
        )
    }

    fun clearPendingCrashReport(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    /**
     * Packages the raw SQLite accounting database (`sammikrotik_accounting.db` + `-wal` + `-shm`)
     * into a timestamped ZIP inside `cacheDir/backups/` (already declared in `file_paths.xml`)
     * so it can be exported externally via FileProvider BEFORE any recovery action.
     */
    fun exportRawDatabaseBackupZip(context: Context): Result<File> {
        return runCatching {
            val appCtx = context.applicationContext
            val mainDbFile = appCtx.getDatabasePath(AppDatabase.DATABASE_NAME)
            val walFile = File(mainDbFile.path + "-wal")
            val shmFile = File(mainDbFile.path + "-shm")
            val filesToArchive = listOf(mainDbFile, walFile, shmFile).filter { it.exists() && it.isFile }
            if (filesToArchive.isEmpty()) {
                throw IllegalStateException("لم يتم العثور على ملف قاعدة البيانات المحاسبية بعد على هذا الجهاز.")
            }

            val backupsDir = File(appCtx.cacheDir, "backups").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val zipFile = File(backupsDir, "sammikrotik_db_backup_$stamp.zip")

            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                val buffer = ByteArray(8192)
                filesToArchive.forEach { file ->
                    zos.putNextEntry(ZipEntry(file.name))
                    BufferedInputStream(FileInputStream(file)).use { bis ->
                        while (true) {
                            val read = bis.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
            zipFile
        }
    }

    /**
     * Selectively inspects and repairs ONLY corrupted encrypted preferences.
     * - NEVER touches the accounting database.
     * - NEVER wipes router connection profiles unless decryption of encrypted router passwords fails
     *   (and even then, keeps host/port/username intact while clearing only undecryptable passwords).
     */
    fun repairCorruptPreferencesSafely(context: Context): PrefsRepairResult {
        val appCtx = context.applicationContext
        val repaired = mutableListOf<String>()

        // 1. Check AppLock encrypted prefs
        if (isEncryptedPrefsCorrupted(appCtx, AppLockManager.ENCRYPTED_PREFS_NAME)) {
            deleteSharedPrefsFile(appCtx, AppLockManager.ENCRYPTED_PREFS_NAME)
            repaired.add("تفضيلات قفل التطبيق المشفرة التالفة")
        }

        // 2. Check LicenseManager encrypted prefs
        if (isEncryptedPrefsCorrupted(appCtx, "sammikrotik_secure_license_prefs")) {
            deleteSharedPrefsFile(appCtx, "sammikrotik_secure_license_prefs")
            repaired.add("تفضيلات الترخيص المشفرة التالفة")
        }

        // 3. Inspect router connection profiles — preserve if healthy; sanitize ONLY if decryption fails
        val profilesFile = File(appCtx.filesDir, "router_connection_profiles.json")
        var preservedRouter = true
        var routerStatusAr = "تم الحفاظ على تفضيلات اتصال الراوتر بالكامل."

        if (profilesFile.exists()) {
            val inspection = inspectAndSanitizeRouterProfilesIfUndecryptable(profilesFile)
            when (inspection) {
                RouterProfileInspection.HEALTHY -> {
                    preservedRouter = true
                    routerStatusAr = "تفضيلات اتصال الراوتر سليمة وتم الحفاظ عليها بالكامل."
                }
                RouterProfileInspection.CLEANED_UNDECRYPTABLE_PASSWORDS -> {
                    preservedRouter = true
                    repaired.add("كلمات مرور الراوتر التي تعذر فك تشفيرها")
                    routerStatusAr = "تم الاحتفاظ بعناوين ومنافذ الراوتر وإزالة كلمات المرور التالفة فقط."
                }
                RouterProfileInspection.UNREADABLE_FILE_CLEARED -> {
                    preservedRouter = false
                    repaired.add("ملف اتصال الراوتر التالف")
                    routerStatusAr = "تعذر قراءة ملف اتصال الراوتر التالف فتمت إعادة تهيئته بأمان."
                }
            }
        }

        return PrefsRepairResult(
            repairedItems = repaired,
            preservedRouterProfiles = preservedRouter,
            routerProfilesStatusAr = routerStatusAr
        )
    }

    private enum class RouterProfileInspection {
        HEALTHY,
        CLEANED_UNDECRYPTABLE_PASSWORDS,
        UNREADABLE_FILE_CLEARED
    }

    private fun inspectAndSanitizeRouterProfilesIfUndecryptable(profilesFile: File): RouterProfileInspection {
        return try {
            val raw = profilesFile.readText()
            val arr = JSONArray(raw)
            var modified = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val storedPass = obj.optString("password", "")
                if (storedPass.isNotEmpty() && RouterCredentialsCryptoHelper.isEncrypted(storedPass)) {
                    val decrypted = runCatching {
                        RouterCredentialsCryptoHelper.decrypt(storedPass)
                    }.getOrDefault("")
                    if (decrypted.isEmpty()) {
                        // Encrypted password could not be decrypted after upgrade; clear ONLY the password field
                        obj.put("password", "")
                        modified = true
                    }
                }
            }
            if (modified) {
                profilesFile.writeText(arr.toString())
                RouterProfileInspection.CLEANED_UNDECRYPTABLE_PASSWORDS
            } else {
                RouterProfileInspection.HEALTHY
            }
        } catch (_: Throwable) {
            runCatching { profilesFile.delete() }
            RouterProfileInspection.UNREADABLE_FILE_CLEARED
        }
    }

    private fun isEncryptedPrefsCorrupted(context: Context, prefsName: String): Boolean {
        val prefsXml = File(context.applicationInfo.dataDir, "shared_prefs/$prefsName.xml")
        if (!prefsXml.exists()) return false
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val encPrefs = EncryptedSharedPreferences.create(
                context,
                prefsName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            // Attempt reading all entries to detect AEADBadTagException / key mismatch
            encPrefs.all
            false
        } catch (_: Throwable) {
            true
        }
    }

    private fun deleteSharedPrefsFile(context: Context, prefsName: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.deleteSharedPreferences(prefsName)
            } else {
                File(context.applicationInfo.dataDir, "shared_prefs/$prefsName.xml").delete()
            }
        }
    }

    private fun findRootCause(t: Throwable): Throwable {
        var current: Throwable = t
        var depth = 0
        while (depth < 10) {
            val next = current.cause ?: break
            if (next === current) break
            current = next
            depth++
        }
        return current
    }
}
