# The web pages call these methods, so they must keep their names.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.wanjotech.mediastudio.SiteBridge { *; }
-keep class com.wanjotech.mediastudio.PreviewBridge { *; }
-dontwarn **

-keep class com.wanjotech.mediastudio.** { *; }
