# ProGuard / R8 Full Mode Rules for SamMikrotik Production Release
# Hardened anti-reverse-engineering configuration

# 1. Aggressive Obfuscation & Repackaging
# Flatten and repackage all obfuscated classes into package 'o' and allow access modification
-repackageclasses 'o'
-allowaccessmodification

# Keep only essential metadata for generic reflection (Room/Retrofit/Moshi) and crash symbolication
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# 2. Room Database and SQLite — keep constructors & KSP-generated AppDatabase_Impl
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
    <init>(...);
}
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Entity class * { *; }
-keep class * extends androidx.room.TypeConverter { *; }
# Keep KSP-generated AppDatabase_Impl and its reflective constructor (critical under -repackageclasses)
-keep class com.example.data.local.AppDatabase_Impl { *; }
-dontwarn androidx.room.paging.**

# 2b. AndroidX Lifecycle, ViewModel & Biometric reflective constructors (R8 Full Mode)
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
    public <init>(...);
}
-keep class androidx.lifecycle.ProcessLifecycleOwner { *; }
-keep class androidx.lifecycle.ProcessLifecycleInitializer { *; }
-keep class androidx.biometric.** { *; }

# 3. Explicitly annotated @Keep DTOs (e.g., Firestore data models)
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

# 4. JSON Serialization (Moshi + Gson) & Retrofit Networking DTOs
-keep class kotlin.Metadata { *; }
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclasseswithmembers class * {
    @com.squareup.moshi.* <methods>;
}
-keepclasseswithmembers class * {
    @com.squareup.moshi.* <fields>;
}
-keep class com.squareup.moshi.** { *; }

# Gson serialization safety (Signature, Annotations, SerializedName, TypeToken)
-keep class com.google.gson.** { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep public class * implements java.lang.reflect.Type
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
    @com.google.gson.annotations.Expose <fields>;
}
-dontwarn com.google.gson.**

# 4b. Preserve all Data, Accounting, Domain, Core, and Backup DTO classes & field names under R8
# Prevents "Missing field in o.xxx" errors during Cloud Backup/Restore and JSON deserialization
-keep class com.example.data.** { *; }
-keepclassmembers class com.example.data.** {
    <fields>;
    <init>(...);
}
-keep class com.example.domain.** { *; }
-keepclassmembers class com.example.domain.** {
    <fields>;
    <init>(...);
}
-keep class com.example.core.** { *; }
-keepclassmembers class com.example.core.** {
    <fields>;
    <init>(...);
}
-keep class com.example.util.AppBackupData { *; }
-keepclassmembers class com.example.util.AppBackupData {
    <fields>;
    <init>(...);
}
-keep class com.example.util.NetworkProfileBackupDto { *; }
-keepclassmembers class com.example.util.NetworkProfileBackupDto {
    <fields>;
    <init>(...);
}
-keep class com.example.util.DataJsonHelper$* { *; }
-keepclassmembers class com.example.util.DataJsonHelper$* {
    <fields>;
    <init>(...);
}

# 4c. Router Credentials, MikroTik Config & Crypto Helper (prevent R8 field obfuscation)
-keep class com.example.data.network.RouterConnectionProfile { *; }
-keep class com.example.data.network.RouterConnectionType { *; }
-keep class com.example.data.network.ConnectionTestResult { *; }
-keep class com.example.data.network.RouterProfilesRepository { *; }
-keep class com.example.data.network.NetworkDevice { *; }
-keep class com.example.data.network.MikrotikApiClient { *; }
-keep class com.example.data.network.MikrotikApiClient$* { *; }
-keep class com.example.util.RouterCredentialsCryptoHelper { *; }
-keep class com.example.util.GoogleServicesConfigHelper { *; }
-keep class com.example.util.WebClientIdResolution { *; }
-keep class com.example.util.WebClientIdSource { *; }
-keep class com.example.util.AppSignatureDiagnosticsHelper { *; }
-keep class com.example.util.SigningDiagnosticsReport { *; }
-keep class com.example.core.firebase.FirebaseInitializer { *; }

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

# Note: LicenseManager and AppIntegrityGuard (in com.example.util) remain intentionally
# obfuscated and repackaged by R8 Full Mode.
