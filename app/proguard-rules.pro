# Kotlinx Serialization serializers for :core:model classes
-keepattributes *Annotation*, InnerClasses, Signature
-keep,includedescriptorclasses class com.sonycompanion.core.model.**$$serializer { *; }
-keepclassmembers class com.sonycompanion.core.model.** {
    *** Companion;
}

# JSch SSH (Access Authen. port 22 tunneling) reflection-loaded crypto, kex, and channel classes
-keep class com.jcraft.jsch.jcraft.** { *; }
-keep class com.jcraft.jsch.jce.** { *; }
-keep class com.jcraft.jsch.DHG* { *; }
-keep class com.jcraft.jsch.DH* { *; }
-keep class com.jcraft.jsch.KeyExchange* { *; }
-keep class com.jcraft.jsch.Signature* { *; }
-keep class com.jcraft.jsch.UserAuth* { *; }
-keep class com.jcraft.jsch.ChannelSession { *; }
-keep class com.jcraft.jsch.ChannelDirectTCPIP { *; }
-keep class com.jcraft.jsch.PortWatcher { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.MethodHandle
