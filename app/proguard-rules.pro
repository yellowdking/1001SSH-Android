-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# gomobile runtime (Seq/Universe/error proxies) and the unified Go core bindings (JNI looks these up by name)
-keep class go.** { *; }
-keep class com.ssh1001.core.** { *; }

# App @Serializable wire models (core/CoreModels + per-slice state) and their generated serializers
-keep @kotlinx.serialization.Serializable class com.ssh1001.app.** { *; }
-keep,includedescriptorclasses class com.ssh1001.app.**$$serializer { *; }
-keepclassmembers class com.ssh1001.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# ZXing QR Code reader/writer (lets R8 strip unused 1D/Aztec/PDF417 codecs)
-keep class com.google.zxing.qrcode.** { *; }

# AndroidX Biometric (support fragment reflection under R8)
-keep class androidx.biometric.** { *; }
