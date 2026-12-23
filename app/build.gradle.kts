import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing: values come from environment variables (GitHub Secrets) or keystore.properties
val keyProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keyProps.getProperty(prop)

val storePath = signingValue("SIGNING_STORE_FILE", "storeFile")

android {
    namespace = "com.iranunlocked.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.iranunlocked.vpn"
        minSdk = 24
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0"
    }

    // Admin app: pass -Padmin=true to Gradle (only used in admin.yml).
    // Without the flag the APK is the plain user app — NO product flavors.
    val isAdmin = (project.findProperty("admin") as? String) == "true"
    if (isAdmin) {
        flavorDimensions += "mode"
        productFlavors {
            create("admin") {
                dimension = "mode"
                applicationId = "com.iranunlocked.admin"
                versionNameSuffix = "-admin"
            }
        }
    }

    signingConfigs {
        if (storePath != null && file(storePath).exists()) {
            create("release") {
                storeFile = file(storePath)
                storePassword = signingValue("SIGNING_STORE_PASSWORD", "storePassword")
                keyAlias = signingValue("SIGNING_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("SIGNING_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true        // R8: shrink + obfuscate the Kotlin/Java code
            isShrinkResources = true      // drop unused resources (smaller APK)
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Both libv2ray.aar and psiphontunnel.aar ship libgojni.so (Go runtime).
            // Keep the one from libv2ray (loaded first from libs/) and pick first on conflict.
            pickFirsts += setOf("lib/arm64-v8a/libgojni.so", "lib/armeabi-v7a/libgojni.so", "lib/x86_64/libgojni.so", "lib/x86/libgojni.so")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
    implementation("com.google.zxing:core:3.5.3")
    // Psiphon tunnel core (repackaged: go.* classes and libgojni.so stripped — already in libv2ray.aar)
    implementation(fileTree(mapOf("dir" to "libs/psiphon", "include" to listOf("*.aar"))))
}
