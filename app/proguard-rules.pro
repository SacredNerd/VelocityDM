# Keep line numbers & source filenames for readable crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Annotations & WebView @JavascriptInterface bridges
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Kotlin Serialization
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep,includedescriptorclasses class com.velocitydm.**$$serializer { *; }
-keepclassmembers class com.velocitydm.** {
    *** Companion;
}
-keepclasseswithmembers class com.velocitydm.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities / DAOs / database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# java.io.Serializable models passed via Intent extras (e.g., ViewerPayloadItem)
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keep class com.velocitydm.feature.filemanager.viewer.ViewerPayloadItem { *; }

# youtubedl-android (yt-dlp + ffmpeg + aria2c wrappers)
-keep class com.yausername.youtubedl_android.** { *; }
-dontwarn com.yausername.youtubedl_android.**

# Archive & Audio tag libraries (desktop / optional AWT & NIO references)
-keep class net.lingala.zip4j.** { *; }
-dontwarn net.lingala.zip4j.**
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.junrar.**
-dontwarn org.tukaani.xz.**
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn javax.imageio.**

# OkHttp / Okio / Media3 / SLF4J optional references
-dontwarn org.slf4j.impl.StaticLoggerBinder
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# aria2c native wrapper (references YoutubeDLException from compileOnly library)
-keep class com.yausername.aria2c.** { *; }
-dontwarn com.yausername.youtubedl_android.YoutubeDLException
