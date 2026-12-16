# FFmpeg decoder is loaded through JNI and reflection by Media3.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn org.jspecify.**
-keep class dev.jdtech.mpv.** { *; }
