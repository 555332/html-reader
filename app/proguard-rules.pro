# Keep Kotlinx Serialization models
# Only PDFTextStripper is used. Bitmap decoding runs in platform PdfRenderer.
-dontwarn com.gemalto.jp2.JP2Decoder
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
