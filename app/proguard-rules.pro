-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.purecopy.reader.**$$serializer { *; }
-keepclassmembers class com.purecopy.reader.** {
    *** Companion;
}
-keepclasseswithmembers class com.purecopy.reader.** {
    kotlinx.serialization.KSerializer serializer(...);
}
