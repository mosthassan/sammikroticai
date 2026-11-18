# ProGuard / R8 Full Mode Rules for SamMikrotik Production Release
# Hardened anti-reverse-engineering configuration

# 1. Aggressive Obfuscation & Repackaging
# Flatten and repackage all obfuscated classes into package 'o' and allow access modification
-repackageclasses 'o'
-allowaccessmodification

# Keep only essential metadata for generic reflection (Room/Retrofit/Moshi) and crash symbolication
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

# 3. Explicitly annotated @Keep DTOs (e.g., Firestore data models)
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# 4. JSON Serialization (Moshi) & Retrofit Networking DTOs only
-keep @com.squareup.moshi.JsonClass class * { *; }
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

# 5. Firebase and Google Play Services
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**

# 6. AndroidX Credential Manager & Google ID
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# 7. Kotlin Coroutines and Flow
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# 8. Jetpack Compose
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**

# 9. AndroidX Security Crypto (KeyStore / AES-GCM) & JCA
-keep class androidx.security.crypto.** { *; }
-keep class javax.crypto.** { *; }
-keep class java.security.** { *; }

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

# Note: LicenseManager, AppIntegrityGuard, com.example.domain.subscription.**,
# com.example.core.**, and com.example.domain.model.** are intentionally NOT kept
# so R8 Full Mode completely obfuscates and repackages licensing and business logic.
