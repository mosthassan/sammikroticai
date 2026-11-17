# ProGuard / R8 Rules for SamMikrotik Production Release

# 1. Line numbers and debugging attributes in crash reports
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# 2. Room Database and SQLite — keep only the minimum required for Room/KSP codegen
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Entity class * { *; }
-keep class * extends androidx.room.TypeConverter { *; }
# Keep KSP-generated AppDatabase_Impl (critical for runtime DB setup)
-keep class com.example.data.local.AppDatabase_Impl {
    public void createAllTables(androidx.sqlite.db.SupportSQLiteDatabase);
    public androidx.room.RoomOpenDelegate createOpenDelegate();
}
-dontwarn androidx.room.paging.**

# 3. Domain Models and Business Entities
-keep class com.example.domain.model.** { *; }

# 4. JSON Serialization (Moshi)
-keepclasseswithmembers class * {
    @com.squareup.moshi.* <methods>;
}
-keepclasseswithmembers class * {
    @com.squareup.moshi.* <fields>;
}
-keep class com.squareup.moshi.** { *; }
-keep interface retrofit2.** { *; }
-keep class retrofit2.** { *; }
-dontwarn retrofit2.**
-dontwarn okhttp3.**
-dontwarn okio.**

# 4. Firebase and Google Play Services
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**

# 5. AndroidX Credential Manager & Google ID
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# 6. Kotlin Coroutines and Flow
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# 7. Jetpack Compose
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**

# 8. AndroidX Security Crypto (KeyStore / AES-GCM)
-keep class androidx.security.crypto.** { *; }

# 9. LicenseManager — keep only public verification API; DO NOT expose internals
-keep class com.example.util.LicenseManager {
    public <init>(...);
    public kotlinx.coroutines.flow.StateFlow getLicenseStatus();
    public kotlin.Result activateLicenseKey(java.lang.String);
    public void clearLicense();
}

# 10. Strip Android Log calls in Release builds (security & performance)
# R8 removes these as side-effect-free calls — no log output in release APK
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static java.lang.String getStackTraceString(java.lang.Throwable);
}

# 11. Keep AndroidKeyStore-related JCA classes used by RouterCredentialsCryptoHelper
-keep class javax.crypto.** { *; }
-keep class java.security.** { *; }
