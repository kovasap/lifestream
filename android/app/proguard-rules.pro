# Keep JavascriptInterface bridge methods intact in release builds
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
