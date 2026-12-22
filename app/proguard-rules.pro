# Kotlinx Serialization serializers for :core:model classes
-keepattributes *Annotation*, InnerClasses, Signature
-keep,includedescriptorclasses class com.sonycompanion.core.model.**$$serializer { *; }
-keepclassmembers class com.sonycompanion.core.model.** {
    *** Companion;
}

# JSch SSH (Access Authen. port 22 tunneling) loads ciphers (including CipherNone),
# kex, MACs, signatures, auth handlers, and channels dynamically via Class.forName.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.MethodHandle
