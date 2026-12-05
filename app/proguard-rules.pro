# Lan2FA R8 / ProGuard Rules

# Strip all Android logging in Release builds to guarantee zero secret/token/OTP leakage
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.lanpinggai.lan2fa.**$$serializer { *; }
-keepclassmembers class com.lanpinggai.lan2fa.** {
    *** Companion;
}
-keepclasseswithmembers class com.lanpinggai.lan2fa.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ML Kit & Firebase ComponentRegistrar (R8 Full Mode fix: keep no-arg constructors!)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    public java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.** { *; }
-keep class com.google.mlkit.vision.common.internal.** { *; }
-keep class com.google.mlkit.vision.barcode.** { *; }
-keep class com.google.android.datatransport.cct.CctBackendFactory {
    public <init>();
}

# CameraX reflective provider
-keep class androidx.camera.camera2.Camera2Config$DefaultProvider {
    public <init>();
}

# Coil 3 SVG ServiceLoader & Decoder
-keep class coil3.svg.** { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget {
    public <init>();
}

# AndroidX Startup Initializers
-keep class * implements androidx.startup.Initializer {
    public <init>();
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
