package com.example

import android.app.Application
import android.util.Log
import com.example.core.firebase.FirebaseInitializer

/**
 * Main Application class for SamMikrotik.
 * Ensures FirebaseApp is initialized at the earliest possible entry point
 * before any Activity, ViewModel, or background service executes.
 */
class SamMikrotikApp : Application() {

    companion object {
        lateinit var instance: SamMikrotikApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.example.util.StartupCrashGuard.install(this)
        try {
            val app = FirebaseInitializer.ensureInitialized(this)
            if (app != null) {
                Log.i("SamMikrotikApp", "FirebaseApp successfully initialized in Application.onCreate: ${app.name}")
            } else {
                Log.w("SamMikrotikApp", "FirebaseInitializer completed in Application.onCreate")
            }
        } catch (e: Throwable) {
            Log.e("SamMikrotikApp", "Error during early Firebase initialization: ${e.message}", e)
        }
        try {
            com.example.util.AppIntegrityGuard.verify(this)
        } catch (e: Throwable) {
            Log.w("SamMikrotikApp", "AppIntegrityGuard check encountered an error: ${e.message}")
        }
        try {
            com.example.util.AppLockManager.getInstance(this).registerLifecycleObserver()
        } catch (e: Throwable) {
            Log.w("SamMikrotikApp", "Could not register AppLockManager lifecycle observer: ${e.message}")
        }
        try {
            com.example.domain.network.DeviceOutageScheduler.initialize(this)
        } catch (e: Throwable) {
            Log.w("SamMikrotikApp", "Could not initialize DeviceOutageScheduler: ${e.message}")
        }
        try {
            com.example.data.sync.AutoCloudBackupCoordinator.initialize(
                application = this,
                db = com.example.data.local.AppDatabase.getInstance(this)
            )
        } catch (e: Throwable) {
            Log.w("SamMikrotikApp", "Could not initialize AutoCloudBackupCoordinator: ${e.message}")
        }
    }
}
