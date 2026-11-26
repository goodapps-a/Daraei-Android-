# ProGuard rules for Daraei (دارایی من)

# Preserve all WebView JavaScript bridge methods (main bridge + local CoinSplash bridge)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve Jetpack Glance ActionCallback classes
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Preserve Moshi generated adapters and widget data models
-keep class com.example.widget.model.** { *; }
