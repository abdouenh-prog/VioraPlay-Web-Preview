# AdMob refers to Android 15 classes it only uses on Android 15.
-dontwarn android.media.LoudnessCodecController
-dontwarn android.media.LoudnessCodecController$OnLoudnessCodecUpdateListener
# VLC: its native code calls back into these classes by name.
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**
