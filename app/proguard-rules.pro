# FFmpeg decoder is loaded through JNI and reflection by Media3.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn org.jspecify.**
-keep class dev.jdtech.mpv.** { *; }
# QuickJS wrapper: JNI looks these classes and members up by name.
-keep class com.whl.quickjs.** { *; }
-dontwarn com.google.re2j.**
