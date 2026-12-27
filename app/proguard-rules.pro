# Project-specific R8 / ProGuard rules for RC

# Preserve line numbers for readable crash stack traces (class/method names stay shrunk/obfuscated).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Native libmpv JNI bridge (dev.jdtech.mpv) — keep methods/classes called from libmpv.so & libplayer.so
-keep class dev.jdtech.mpv.** { *; }
-keep interface dev.jdtech.mpv.** { *; }

# Keep OkHttp optional platform warnings quiet under R8 full mode
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**

# Preserve AndroidX CameraX & Compose annotations/reflective entry points
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep DataStore / protobuf generated fields if any
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# Strip verbose and debug logs in release builds for smaller bytecode and zero runtime overhead
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
