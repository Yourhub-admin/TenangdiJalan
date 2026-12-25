# TenangdiJalan (com.tenangjalan) - ProGuard / R8 rules

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Pertahankan komponen utama & entry points
-keep class com.tenangjalan.MainActivity { *; }
-keep class com.tenangjalan.MotionOverlayService { *; }
-keep class com.tenangjalan.MotionTileService { *; }

# Pertahankan model data, config, & engine yang mungkin diakses via refleksi/JSON/prefs
-keep class com.tenangjalan.MotionConfig** { *; }
-keep class com.tenangjalan.TripRecord { *; }
-keep class com.tenangjalan.TripHistoryStore** { *; }
-keep class com.tenangjalan.GpsSpeedFilter** { *; }
-keep class com.tenangjalan.TripSmoothnessEngine** { *; }
-keep class com.tenangjalan.StandardLayout** { *; }
-keep class com.tenangjalan.RaindropLayout** { *; }
-keep class com.tenangjalan.SmoothExtrudeRenderer** { *; }

# Pertahankan Custom Views & konstruktor XML / programmatic
-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Pertahankan enum values() & valueOf()
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Hindari R8 membuang BuildConfig
-keepclassmembers class **.BuildConfig {
    public static final boolean DEBUG;
    public static final java.lang.String APPLICATION_ID;
    public static final java.lang.String BUILD_TYPE;
    public static final int VERSION_CODE;
    public static final java.lang.String VERSION_NAME;
}

# Opsional: bersihkan log debug/verbose saat release
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
