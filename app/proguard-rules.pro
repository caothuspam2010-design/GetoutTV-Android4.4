# Keep app classes
-keep class com.linor.vn.getout.** { *; }

# Keep AndroidX & MultiDex & FileProvider (OTA auto-update)
-keep class androidx.multidex.** { *; }
-keep class androidx.core.content.FileProvider { *; }
-dontwarn androidx.multidex.**

# Keep ExoPlayer & FFmpeg native JNI methods
-keep class com.google.android.exoplayer2.** { *; }
-keep class com.google.android.exoplayer2.ext.ffmpeg.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn com.google.android.exoplayer2.**

# Keep OkHttp & Okio
-keepattributes Signature
-keepattributes *Annotation*
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# Keep Conscrypt (BoringSSL TLS 1.2/1.3 for Android 4.4)
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**

# Keep Gson
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# Keep Glide & OkHttp3 integration
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep public class * extends com.bumptech.glide.module.AppGlideModule
-keep class com.bumptech.glide.integration.okhttp3.** { *; }
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}
-dontwarn com.bumptech.glide.**

