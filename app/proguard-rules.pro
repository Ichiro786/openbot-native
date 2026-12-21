-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class bot.openbot.nativeapp.**$$serializer { *; }
-keepclassmembers class bot.openbot.nativeapp.** { *** Companion; }
-keepclasseswithmembers class bot.openbot.nativeapp.** { kotlinx.serialization.KSerializer serializer(...); }
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.internal.platform.**

# The WebRTC AAR looks up Java types and callbacks by name from JNI.
-keep class org.webrtc.** { *; }
# libjingle calls this outside org.webrtc during JNI_OnLoad.
-keep class org.jni_zero.JniZero { private static java.lang.Object[] init(); }

# Bouncy Castle registers the Ed25519 services by class name.
-keep class org.bouncycastle.jcajce.provider.asymmetric.EdEC$Mappings { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.edec.** { *; }
