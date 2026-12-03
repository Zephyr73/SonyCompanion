# Keep Kotlinx Serialization generated serializers & companion classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.sonycompanion.core.model.**$$serializer { *; }
-keepclassmembers class com.sonycompanion.core.model.** {
    *** Companion;
}

# JSch SSH (Access Authen. port 22 tunneling) reflection-loaded crypto/kex classes
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
