package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.util.RouterCredentialsCryptoHelper
import com.example.util.StartupCrashGuard
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
class StartupCrashGuardAndMigrationsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        StartupCrashGuard.clearPendingCrashReport(context)
    }

    @Test
    fun roomMigrations_areIdempotentWhenColumnsAlreadyExist() {
        val dbName = "test_idempotent_migrations_${System.nanoTime()}.db"
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE treasury_accounts (id TEXT PRIMARY KEY NOT NULL, allowNegative INTEGER NOT NULL DEFAULT 0)")
                    db.execSQL("CREATE TABLE organizations (id TEXT PRIMARY KEY NOT NULL, equityShareMode TEXT NOT NULL DEFAULT 'DERIVED_FROM_CAPITAL', allowNegativeStock INTEGER NOT NULL DEFAULT 0, timeZone TEXT NOT NULL DEFAULT 'Asia/Aden')")
                    db.execSQL("CREATE TABLE documents (id TEXT PRIMARY KEY NOT NULL, revision INTEGER NOT NULL DEFAULT 0)")
                    db.execSQL("CREATE TABLE journal_entries (id TEXT PRIMARY KEY NOT NULL, entryNumber INTEGER NOT NULL, createdAt INTEGER NOT NULL, reversalOfEntryId TEXT)")
                    db.execSQL("CREATE TABLE number_sequences (docType TEXT NOT NULL, fiscalYear INTEGER NOT NULL, nextVal INTEGER NOT NULL, PRIMARY KEY(docType, fiscalYear))")
                    db.execSQL("CREATE TABLE parties (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, assignedAgentId TEXT)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        try {
            // Re-running ALL migrations on tables that already have the target columns must NEVER throw duplicate column name
            AppDatabase.MIGRATION_1_2.migrate(rawDb)
            AppDatabase.MIGRATION_2_3.migrate(rawDb)
            AppDatabase.MIGRATION_3_4.migrate(rawDb)
            AppDatabase.MIGRATION_4_5.migrate(rawDb)
            // Run MIGRATION_4_5 a second time to verify strict idempotency
            AppDatabase.MIGRATION_4_5.migrate(rawDb)
        } finally {
            rawDb.close()
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun startupCrashGuard_recordsReadsAndClearsCrashReport() {
        assertNull(StartupCrashGuard.getPendingCrashReport(context))

        val err = IllegalStateException("Room cannot verify data integrity", RuntimeException("Schema mismatch"))
        StartupCrashGuard.recordCrash(context, err, "COLD_START")

        val report = StartupCrashGuard.getPendingCrashReport(context)
        assertNotNull(report)
        assertEquals("COLD_START", report!!.stage)
        assertEquals(RuntimeException::class.java.name, report.exceptionClass)
        assertTrue(report.message.contains("Schema mismatch"))
        assertTrue(report.toFormattedDiagnosticText().contains("SamMikrotik Startup Diagnostic Report"))

        StartupCrashGuard.clearPendingCrashReport(context)
        assertNull(StartupCrashGuard.getPendingCrashReport(context))
    }

    @Test
    fun exportRawDatabaseBackupZip_packagesAccountingDbFileWithoutOpeningRoom() {
        val dbFile = context.getDatabasePath(AppDatabase.DATABASE_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("SQLite mock header bytes for emergency export test")

        val exportRes = StartupCrashGuard.exportRawDatabaseBackupZip(context)
        assertTrue("Emergency DB export must succeed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)
        val zipFile = exportRes.getOrThrow()
        assertTrue(zipFile.exists() && zipFile.length() > 0L)

        ZipFile(zipFile).use { zf ->
            val entry = zf.getEntry(AppDatabase.DATABASE_NAME)
            assertNotNull("ZIP must contain sammikrotik_accounting.db", entry)
        }
        zipFile.delete()
    }

    @Test
    fun repairCorruptPreferencesSafely_preservesHealthyRouterProfilesAndSanitizesOnlyUndecryptablePasswords() {
        val profilesFile = File(context.filesDir, "router_connection_profiles.json")
        val validEncryptedPass = RouterCredentialsCryptoHelper.encrypt("MySecretPass123")

        // 1. Healthy router profile must remain completely untouched
        val healthyArray = JSONArray().put(
            JSONObject().apply {
                put("id", "r1")
                put("name", "Main CCR")
                put("host", "10.0.0.1")
                put("apiPort", 8728)
                put("username", "admin")
                put("password", validEncryptedPass)
            }
        )
        profilesFile.writeText(healthyArray.toString())

        val healthyRes = StartupCrashGuard.repairCorruptPreferencesSafely(context)
        assertTrue(healthyRes.preservedRouterProfiles)
        val afterHealthy = JSONArray(profilesFile.readText()).getJSONObject(0)
        assertEquals("10.0.0.1", afterHealthy.getString("host"))
        assertEquals(validEncryptedPass, afterHealthy.getString("password"))

        // 2. Corrupted encrypted password must clear ONLY password while preserving host/port/username
        val corruptArray = JSONArray().put(
            JSONObject().apply {
                put("id", "r1")
                put("name", "Main CCR")
                put("host", "192.168.88.1")
                put("apiPort", 8728)
                put("username", "netadmin")
                put("password", "ENC:v1:INVALID_IV:INVALID_CIPHERTEXT")
            }
        )
        profilesFile.writeText(corruptArray.toString())

        val repairedRes = StartupCrashGuard.repairCorruptPreferencesSafely(context)
        assertTrue(repairedRes.preservedRouterProfiles)
        val afterRepair = JSONArray(profilesFile.readText()).getJSONObject(0)
        assertEquals("192.168.88.1", afterRepair.getString("host"))
        assertEquals(8728, afterRepair.getInt("apiPort"))
        assertEquals("netadmin", afterRepair.getString("username"))
        assertEquals("", afterRepair.getString("password"))
    }

    @Test
    fun proguardRules_keepRoomImplAndViewModelConstructorsForR8FullMode() {
        val candidates = listOf(File("app/proguard-rules.pro"), File("proguard-rules.pro"))
        val proguardFile = candidates.firstOrNull { it.exists() }
        assertNotNull("proguard-rules.pro must exist", proguardFile)
        val text = proguardFile!!.readText()
        assertTrue(text.contains("-keep class com.example.data.local.AppDatabase_Impl { *; }"))
        assertTrue(text.contains("-keep class * extends androidx.lifecycle.AndroidViewModel"))
        assertTrue(text.contains("-keep class * extends androidx.lifecycle.ViewModel"))
    }
}
