# Readync's R8 rules. R8 makes the release build faster and smaller; these keep what's reached by
# name or from native code.

# Keep names readable: crash reports (Settings › Send crash report) stay easy to follow.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Read by name (Backup checks which edition it is).
-keep class io.github.prithirajn.readync.BuildConfig { *; }

# The on-device AI: native code calls back into these classes.
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# Background work is created by name.
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }

# Things only some phones or library versions have.
-dontwarn org.jetbrains.annotations.**
-dontwarn javax.annotation.**
-dontwarn kotlinx.coroutines.debug.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.slf4j.**

# JSch picks its ciphers, key exchanges and signatures by class name at runtime.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.bouncycastle.**
-dontwarn org.newsclub.**
-dontwarn com.sun.jna.**
-dontwarn org.ietf.jgss.**
-dontwarn org.apache.logging.**

# The reading room calls these from its page (LibraryRoomActivity.Bridge): keep them as they are.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# The reading sim (pro): Godot calls its Java side through JNI and our bridge's methods by name.
-keep class org.godotengine.** { *; }
-dontwarn org.godotengine.**
-keep class io.github.prithirajn.readync.SimBridge { *; }

# Pro: youtubedl-android (yt-dlp for a reel's video). Its classes and Jackson's are read reflectively.
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn org.apache.commons.compress.**
-dontwarn java.beans.**
# Its unzipping (commons-compress) makes its zip extra-field classes by reflection: kept whole.
-keep class org.apache.commons.compress.** { *; }
-keep class org.apache.commons.io.** { *; }

# Tesseract and Leptonica: their native code finds these classes, fields and methods by name.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
