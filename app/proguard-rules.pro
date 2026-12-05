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
