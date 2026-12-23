# ---------------------------------------------------------------------------
# IranUnlocked R8 / ProGuard rules
#
# Goal: obfuscate our own code as hard as possible while keeping anything that
# is reached through JNI, the Go mobile bridge, or reflection working.
# ---------------------------------------------------------------------------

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

# --- Psiphon tunnel core (psiphontunnel.aar) --------------------------------
-keep class psi.** { *; }
-keep interface psi.** { *; }
-keep class * implements psi.PsiphonProvider { *; }
-dontwarn ca.psiphon.**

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

# Keep line numbers OUT to maximise obfuscation; R8 still writes mapping.txt
# under app/build/outputs/mapping/release/ for de-obfuscating crash reports.
