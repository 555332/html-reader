# Keep JS bridge methods exposed to WebView
-keepclassmembers class com.local.htmlreader.ui.ReaderJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.local.htmlreader.data.**$$serializer { *; }
-keepclassmembers class com.local.htmlreader.data.** {
    *** Companion;
}
