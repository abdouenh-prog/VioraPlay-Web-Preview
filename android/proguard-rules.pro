# The page calls these methods by name.
-keepclassmembers class com.vioraplay.tv.MainActivity$Bridge { @android.webkit.JavascriptInterface <methods>; }
-keepclassmembers class com.vioraplay.tv.AdsBridge { @android.webkit.JavascriptInterface <methods>; }
-keepattributes JavascriptInterface
# AdMob refers to Android 15 classes it only uses on Android 15.
-dontwarn android.media.LoudnessCodecController
-dontwarn android.media.LoudnessCodecController$OnLoudnessCodecUpdateListener
