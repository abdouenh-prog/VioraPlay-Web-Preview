# The page calls these methods by name.
-keepclassmembers class com.vioraplay.tv.MainActivity$Bridge { @android.webkit.JavascriptInterface <methods>; }
-keepclassmembers class com.vioraplay.tv.AdsBridge { @android.webkit.JavascriptInterface <methods>; }
-keepattributes JavascriptInterface
