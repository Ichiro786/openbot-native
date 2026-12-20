-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class bot.openbot.nativeapp.**$$serializer { *; }
-keepclassmembers class bot.openbot.nativeapp.** { *** Companion; }
-keepclasseswithmembers class bot.openbot.nativeapp.** { kotlinx.serialization.KSerializer serializer(...); }
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.internal.platform.**

# The WebRTC AAR looks up Java types and callbacks by name from JNI.
-keep class org.webrtc.** { *; }
