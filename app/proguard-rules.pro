# ============================================================
# ShadowCore ProGuard / R8 Rules
# ============================================================

# --- Room ---
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# --- Hilt ---
-keepclasseswithmembers class * {
    @dagger.* <methods>;
}
-keep class dagger.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.internal.Binding
-keep class * extends dagger.internal.ModuleAdapter

# --- Shizuku ---
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-keep class com.shadowcore.app.engine.avf.AvfShellUserService { *; }
-keep class com.shadowcore.app.engine.avf.IAvfShellService** { *; }
-keep class com.shadowcore.app.engine.avf.IAvfOutputListener** { *; }

# --- Optional BlackBox Engine (reflection safety) ---
-keep class top.niunaijun.blackbox.** { *; }
-dontwarn top.niunaijun.blackbox.**

# --- Google Play Billing ---
-keep class com.android.vending.billing.**

# --- Coroutines ---
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# --- Compose ---
-dontwarn androidx.compose.**

# --- Data & Engine Models ---
-keep class com.shadowcore.app.data.local.entity.** { *; }
-keep class com.shadowcore.app.domain.model.** { *; }
-keep class com.shadowcore.app.engine.** { *; }
