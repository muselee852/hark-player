# FFmpeg decoder is loaded through JNI and reflection by Media3.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn org.jspecify.**
-keep class dev.jdtech.mpv.** { *; }
# QuickJS wrapper: JNI looks these classes and members up by name.
-keep class com.whl.quickjs.** { *; }
-dontwarn com.google.re2j.**
# TVBox jar spiders are loaded at runtime and link against these classes by name: the catvod base classes,
# and the libraries jars commonly expect the host app to provide (OkHttp, Okio, jsoup).
-keep class com.github.catvod.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class org.jsoup.** { *; }
