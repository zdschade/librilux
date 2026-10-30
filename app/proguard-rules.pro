# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.librilux.app.**$$serializer { *; }
-keepclassmembers class com.librilux.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.librilux.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

