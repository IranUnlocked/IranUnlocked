# ---------------------------------------------------------------------------
# IranUnlocked R8 / ProGuard rules
#
# Keep Go/JNI bridges intact while applying standard R8 optimisations.
# Line numbers & source file are preserved so crash reports remain readable
# and antivirus heuristics see a normal app rather than heavily packed code.
# ---------------------------------------------------------------------------

# --- Preserve debugging info (reduces AV false-positives) ------------------
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# --- Go mobile bridge + Xray core (libv2ray.aar) ---------------------------
# These classes are called across the JNI boundary by the native Go runtime,
# so their names and members must survive obfuscation.
-keep class go.** { *; }
-keep class libv2ray.** { *; }
-keep interface go.** { *; }
-keep interface libv2ray.** { *; }
# Our callback objects are reached from native code via these interfaces.
-keep class * implements libv2ray.CoreCallbackHandler { *; }

# --- Native method names (JNI) ---------------------------------------------
-keepclasseswithmembernames class * {
    native <methods>;
}

# --- ZXing (QR encode/decode) ----------------------------------------------
# Called directly, but keep it whole to be safe against internal reflection.
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# --- Kotlin runtime bits that reflection/metadata may touch -----------------
-keepclassmembers class **$WhenMappings { <fields>; }
-keepclassmembers class kotlin.Metadata { *; }
-dontwarn kotlin.**

# --- Enums (valueOf / values used by the platform) --------------------------
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- Parcelables (if any are added later) -----------------------------------
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Activities / Services / Receivers declared in the manifest are kept by R8
# automatically, so no explicit rules are needed for them.

# R8 writes mapping.txt under app/build/outputs/mapping/release/ for
# de-obfuscating crash reports.  Line numbers are kept (see top of file).
