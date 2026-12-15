import java.util.Properties

// Send to Readync: a small app for a tablet or phone with Mihon but without Readync. It passes
// each new Mihon backup on to Readync on your phone, sealed with the key from pairing, through
// the same private ntfy topic as readync.github.io/send. A manual backup saved to "Send to
// Readync" (Mihon's save screen) goes at once; automatic backups as soon as Android notices them.
// Public: nothing private in it. Signed with the shared edition's key and released beside it.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.prithirajn.readync.send"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.prithirajn.readync.send"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
    }

    val keyFile = rootProject.file("signing/signing-shared.properties")
    if (keyFile.exists()) {
        val p = Properties().apply { keyFile.inputStream().use { load(it) } }
        signingConfigs.create("shared") {
            storeFile = rootProject.file("signing/" + p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // The same coroutines as Readync (already fetched).
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Scans Readync's pairing code with Google's own scanner: no camera permission here.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
