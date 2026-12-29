# SLAP — ProGuard / R8 Keep Rules for Release Hardening

# Preserve annotations, inner classes, and stack trace metadata for CrashLogStore & Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, SourceFile, LineNumberTable

# Android Manifest entry points (keep public constructors & framework callbacks)
-keep public class app.slap.stickers.SlapApplication { *; }
-keep public class app.slap.stickers.MainActivity { *; }
-keep public class app.slap.stickers.whatsapp.StickerContentProvider { *; }

# FFmpegKit & SmartException (JNI native callbacks — must never be stripped or renamed)
-keep class com.antonkarpenko.ffmpegkit.** { *; }
-keep class com.arthenica.smartexception.** { *; }
-dontwarn com.antonkarpenko.ffmpegkit.**
-dontwarn com.arthenica.smartexception.**

# ML Kit Subject Segmentation & Vision Common
-keep class com.google.mlkit.vision.segmentation.subject.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Kotlinx Serialization & SLAP Data Models
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class app.slap.stickers.model.** { *; }
-keep,includedescriptorclasses class app.slap.stickers.model.**$$serializer { *; }
-keepclassmembers class app.slap.stickers.model.** {
    *** Companion;
}
-keepclasseswithmembers class app.slap.stickers.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Media3 PlayerView XML inflation (res/layout/view_slap_texture_player.xml)
-keep class androidx.media3.ui.PlayerView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
