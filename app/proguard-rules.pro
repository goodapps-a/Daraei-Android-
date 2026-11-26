# ProGuard rules for Daraei (دارایی من)

# Preserve WebView JavaScript bridge methods
-keepclassmembers class com.example.bridge.DaraeiJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve Jetpack Glance ActionCallback classes
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}

# Preserve Moshi generated adapters and widget data models
-keep class com.example.widget.model.** { *; }
