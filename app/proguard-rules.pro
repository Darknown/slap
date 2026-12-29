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

# ML Kit, Firebase Components & DataTransport (R8 full mode strips <init>() without explicit member rules!)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    *;
}
-keep class com.google.mlkit.common.** { *; }
-keep class com.google.mlkit.vision.segmentation.subject.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-keep class * implements com.google.android.datatransport.runtime.backends.BackendFactory {
    public <init>();
    *;
}
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# AndroidX Startup, Lifecycle ViewModels, VersionedParcelable, Room/WorkManager reflective constructors
-keep class * implements androidx.startup.Initializer {
    public <init>();
}
-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.ViewModel {
    public <init>();
    public <init>(androidx.lifecycle.SavedStateHandle);
}
-keepclassmembers,allowobfuscation class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
    public <init>(android.app.Application, androidx.lifecycle.SavedStateHandle);
}
-keep class * implements androidx.versionedparcelable.VersionedParcelable {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Coil 3 ServiceLoader targets
-keep class * implements coil3.util.DecoderServiceLoaderTarget {
    public <init>();
    *;
}
-keep class * implements coil3.util.FetcherServiceLoaderTarget {
    public <init>();
    *;
}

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
