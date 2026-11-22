# ProGuard / R8 Full Mode Rules for SamMikrotik Production Release
# High-ratio DEX shrinking, optimization, and obfuscation while safeguarding
# JSON/Backup DTOs, Room entities, Router credentials, and reflection boundaries.

# 1. Aggressive Obfuscation & Repackaging
-repackageclasses 'o'
-allowaccessmodification

# Keep line numbers/annotations for Play Console crash symbolication and reflection metadata
-keepattributes SourceFile,LineNumberTable
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeVisibleTypeAnnotations
-keepattributes AnnotationDefault,Signature,InnerClasses,EnclosingMethod

# 2. Room Database and SQLite — keep DB entrypoints, Entities, DAOs & KSP AppDatabase_Impl
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
    <init>(...);
}
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Entity class * {
    <fields>;
    <init>(...);
    <methods>;
}
-keep class * extends androidx.room.TypeConverter { *; }
-keep class com.example.data.local.AppDatabase_Impl { *; }
-dontwarn androidx.room.paging.**

# 3. AndroidX Lifecycle, ViewModel & Startup reflection
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
    public <init>(...);
}
-keepnames class androidx.lifecycle.ProcessLifecycleOwner
-keepnames class androidx.lifecycle.ProcessLifecycleInitializer

# 4. Explicitly annotated @Keep models (keep fields & constructors; allow unused helpers/logic elsewhere to optimize)
-keep @androidx.annotation.Keep class * {
    <fields>;
    <init>(...);
}
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <fields>;
}
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <methods>;
}
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}
# For @Keep enums, keep enum constants and values()/valueOf()
-keepclassmembers @androidx.annotation.Keep enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}

# 5. Kotlin Metadata & Enums (required for Moshi KotlinJsonAdapterFactory & enum reflection)
-keep class kotlin.Metadata { *; }
-keep @com.squareup.moshi.JsonClass class * {
    <fields>;
    <init>(...);
}
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.Json <methods>;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Gson annotations safety if referenced transitively
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
    @com.google.gson.annotations.Expose <fields>;
}
-dontwarn com.google.gson.**

# 6. Targeted Serialization & Router Models Protection (fields & constructors ONLY)
# Prevents "Missing field in o.xxx" and router decryption issues without blocking R8 optimization
# on repositories, API clients, use-cases, or external libraries.
-keepnames class com.example.util.AppBackupData
-keepclassmembers class com.example.util.AppBackupData {
    <fields>;
    <init>(...);
}
-keepnames class com.example.util.NetworkProfileBackupDto
-keepclassmembers class com.example.util.NetworkProfileBackupDto {
    <fields>;
    <init>(...);
}
-keepnames class com.example.util.DataJsonHelper$*
-keepclassmembers class com.example.util.DataJsonHelper$* {
    <fields>;
    <init>(...);
}
-keepnames class com.example.domain.usecase.BackupExportResult
-keepclassmembers class com.example.domain.usecase.BackupExportResult {
    <fields>;
    <init>(...);
}
-keepnames class com.example.domain.usecase.LocalChangesSinceSyncReport
-keepclassmembers class com.example.domain.usecase.LocalChangesSinceSyncReport {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.network.RouterConnectionProfile
-keepclassmembers class com.example.data.network.RouterConnectionProfile {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.network.ConnectionTestResult
-keepclassmembers class com.example.data.network.ConnectionTestResult {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.network.NetworkDevice
-keepclassmembers class com.example.data.network.NetworkDevice {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.network.NetworkConfig
-keepclassmembers class com.example.data.network.NetworkConfig {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.network.SubnetRange
-keepclassmembers class com.example.data.network.SubnetRange {
    <fields>;
    <init>(...);
}
-keepnames class com.example.data.card.*
-keepclassmembers class com.example.data.card.* {
    <fields>;
    <init>(...);
}
-keepnames class com.example.core.model.*
-keepclassmembers class com.example.core.model.* {
    <fields>;
    <init>(...);
}

# 7. Kotlin Coroutines & Networking Warnings
# (Firebase, Play Services, Compose, Credentials, OkHttp, and Security Crypto rely on their
#  own AAR consumer-proguard-rules so R8 can shrink, optimize, and obfuscate unused DEX code.)
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# 7b. AndroidX Credential Manager, HiddenActivity, Google ID & Legacy Google Sign-In
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
-keep class androidx.credentials.playservices.HiddenActivity { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.android.gms.auth.api.signin.** { *; }
-keepclassmembers class com.google.android.libraries.identity.googleid.** {
    <fields>;
    <methods>;
}

-dontwarn retrofit2.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.compose.**
-dontwarn androidx.biometric.**
-dontwarn androidx.credentials.**

# 8. Strip Android Log calls in Release builds (security & DEX size)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static java.lang.String getStackTraceString(java.lang.Throwable);
}
