import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("dev.detekt")
}

android {
    namespace = "io.github.prithirajn.readync"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.prithirajn.trackersync"
        minSdk = 26
        targetSdk = 36
        versionCode = 1030
        versionName = "5.30.24"
        // Only the processors phones and e-readers use (64-bit and older 32-bit ARM). The on-device
        // AI, text recognition and barcode libraries are native code, one copy per processor type, so
        // leaving out x86 (emulators, a few old tablets) takes away about half the APK.
        // 64-bit ARM only (every phone of the last several years, both test phones): each native
        // library (on-device AI, text recognition, barcodes) would otherwise come twice.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Native libraries stored compressed in the APK (a smaller download); Android unpacks them on install.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    // The reading sim is its own app now (Readync Room, app/src/private/room-app): no pack here.
    androidResources { ignoreAssetsPatterns += "!sim.pck" }

    // Each edition has its own signing key, the same for every build of it, on any PC or on GitHub
    // Actions. Android only installs an update over an app (keeping its data, including tracker
    // sign-ins) when both are signed with the same key; a different key forces an uninstall, which
    // erases them. So never change either key once the app is installed.
    //   Yours ("full"):        signing/signing.properties        (your original key)
    //   Shared ("lite"):       signing/signing-shared.properties (its own key)
    // The keys live in signing/: keep them, back them up, and keep this project private.
    fun key(name: String, file: String) = rootProject.file("signing/$file").takeIf { it.exists() }?.let { f ->
        val p = Properties().apply { f.inputStream().use { load(it) } }
        signingConfigs.create(name) {
            storeFile = rootProject.file("signing/" + p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }
    val fullKey = key("full", "signing.properties")
    val sharedKey = key("shared", "signing-shared.properties")
    // On GitHub Actions a release must be signed with the real keys: without signing/ it would fall
    // back to a throwaway debug key, and phones refuse it as an update (4.19.12 went out that way).
    if (System.getenv("CI") == "true" && (fullKey == null || sharedKey == null) &&
        gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }) {
        throw GradleException("signing/ is missing from the project: release APKs would be signed with a debug key. Put signing/ in the zip.")
    }

    // Two editions from the same code, both called Readync. "full" is yours. "lite" is the one to
    // share: its own app (its own ID, so it installs beside yours; a dog-eared icon; its own key)
    // and no Kindle, Libby or Audible: their sources are swapped for empty stand-ins (src/stubs),
    // so their code isn't in it at all.
    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            dimension = "edition"
            resValue("string", "app_name", "Readync")
            buildConfigField("boolean", "FULL", "true")
            buildConfigField("boolean", "PLAY_BOOKS", "true")
            signingConfig = fullKey ?: signingConfigs.getByName("debug")
        }
        create("lite") {
            dimension = "edition"
            applicationIdSuffix = ".lite"
            resValue("string", "app_name", "Readync")
            buildConfigField("boolean", "FULL", "false")
            buildConfigField("boolean", "PLAY_BOOKS", "false")
            signingConfig = sharedKey ?: signingConfigs.getByName("debug")
        }
        // The shared edition with the Play Books features (a screen reader and notification access),
        // which Google Play Protect refuses in a browser download, so they're not in "lite" (its
        // manifest takes them out). The same app: same ID, key and version code, so either installs
        // over the other. Its version name tells Obtainium the two apart.
        create("books") {
            dimension = "edition"
            applicationIdSuffix = ".lite"
            versionNameSuffix = "-playbooks"
            resValue("string", "app_name", "Readync")
            buildConfigField("boolean", "FULL", "false")
            buildConfigField("boolean", "PLAY_BOOKS", "true")
            signingConfig = sharedKey ?: signingConfigs.getByName("debug")
        }
    }

    // The parts that aren't in the public code live in src/private, which only the private repo
    // has: Your collection, and the Kindle, Libby and Audible connections. Without it (the
    // public repo), the build uses the stand-ins in src/stubs, so it still builds and runs.
    // The shared edition never gets Kindle, Libby or Audible, even when building privately, nor
    // the reading corner (it keeps the reading room).
    val hasPrivate = file("src/private").exists()
    sourceSets {
        getByName("main") { java.srcDir(if (hasPrivate) "src/private/studio" else "src/stubs/studio") }
        getByName("full") {
            java.srcDir(if (hasPrivate) "src/private/connectors" else "src/stubs/connectors")
            // The reading corner (pro only): its activity, page and manifest entry.
            java.srcDir(if (hasPrivate) "src/private/corner/java" else "src/stubs/corner")
            // Reading a reel's video (pro only): yt-dlp downloads it for a moment.
            java.srcDir(if (hasPrivate) "src/private/reels/java" else "src/stubs/reels")
            if (hasPrivate) {
                res.srcDir("src/private/reels/res")
                // The pro networks' marks (Instagram), kept out of the public code.
                res.srcDir("src/private/connectors-res")
                assets.srcDir("src/private/corner/assets")
                manifest.srcFile("src/private/corner/AndroidManifest.xml")
            }
        }
        for (shared in listOf("lite", "books")) getByName(shared) {
            java.srcDir("src/stubs/connectors"); java.srcDir("src/stubs/corner"); java.srcDir("src/stubs/reels")
        }
        getByName("books") { res.srcDir("src/lite/res") }
        // Tests of the private connections (Audible…): only where the private code is.
        if (hasPrivate) getByName("testFull") { java.srcDir("src/private/test") }
    }

    buildTypes {
        // The edition's own key, not the build type's (the debug build type would otherwise use
        // Android's throwaway debug key).
        debug {
            signingConfig = null
        }
        release {
            // R8 on: Compose runs a good deal faster with it (smoother scrolling and opening of
            // screens), and the APK is smaller. Names are kept (-dontobfuscate), so crash reports
            // still read plainly. What must stay as it is is listed in proguard-rules.pro.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // A fake WebDAV server in unit tests needs PROPFIND, which the JVM's HTTP client only takes this way (11 Dec).
    testOptions {
        unitTests.all { it.jvmArgs("--add-opens", "java.base/java.net=ALL-UNNAMED", "--add-opens", "java.base/sun.net.www.protocol.http=ALL-UNNAMED") }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    // Web page view in dark mode (algorithmic darkening) on WebViews that support it.
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Web-novel chapters cleaned into XHTML for the EPUBs sent to a CrossPoint reader.
    implementation("org.jsoup:jsoup:1.18.3")
    // jsoup marks its types with JSpecify nullness; the annotations are needed to compile against them.
    compileOnly("org.jspecify:jspecify:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Reads the page number off a photo of a page, on the phone (Latin script model bundled).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Reads pages in every other script, on the phone (Tesseract, Apache 2.0); each language's file is fetched once.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // KOReader on a Kindle/Kobo over its own SSH server (SFTP and commands), for highlights and bookmarks without a plugin.
    implementation("com.github.mwiede:jsch:0.2.20")
    // Runs a language model you add (Gemma, Qwen, Llama, Phi… as .litertlm) on the phone, for the AI helpers.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
    // Reads a book's ISBN barcode off a photo of the back cover, on the phone.
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // Pro only: yt-dlp with its own Python, to download a reel's video for a moment and read its books.
    if (file("src/private").exists()) add("fullImplementation", "io.github.junkfood02.youtubedl-android:library:0.18.1")
    // A live barcode scanner (Google's, run by Play services): a framing box over the camera that
    // reads the ISBN the moment it's in view. Needs no camera permission in this app.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // Draws your library and bookshop cards' barcodes (Code 128, Code 39, Codabar, EAN, QR) to show at the counter.
    implementation("com.google.zxing:core:3.5.3")
    // Google Books: your Google account's permission for your Books library, asked through Google's
    // own sheet on the phone (Play services' authorization), so no password or client secret here.
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    // Plain JVM tests (src/test): SnapshotLimitTest guards the 255-slot limit that kept 4.33.0 from starting.
    testImplementation("junit:junit:4.13.2")
    // The real org.json for unit tests (Android's is a stub off the phone).
    testImplementation("org.json:json:20240303")
    // Reading an ISBN live off the camera when it's only printed (no barcode): the camera's
    // frames, read for a barcode and for text as they come.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
}

// Code checks. `gradlew detekt` checks the public code against config/detekt/baseline.xml (old findings
// are listed there, so only new ones fail). The private code has its own baseline inside src/private,
// so the public baseline never names a private file. New baselines: detektBaseline / detektPrivateBaseline.
detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = rootProject.file("config/detekt/baseline.xml")
    source.setFrom("src/main/java", "src/lite/java", "src/stubs")
}
if (file("src/private").exists()) {
    val privateSrc = listOf("src/private/connectors", "src/private/corner/java", "src/private/studio", "src/private/room-app/src/main/java")
    val privateBaseline = file("src/private/detekt-baseline.xml")
    tasks.register<dev.detekt.gradle.Detekt>("detektPrivate") {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        setSource(files(privateSrc))
        if (privateBaseline.exists()) baseline.set(privateBaseline)
        detektClasspath.setFrom(configurations.getByName("detekt"))
    }
    tasks.register<dev.detekt.gradle.DetektCreateBaselineTask>("detektPrivateBaseline") {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        setSource(files(privateSrc))
        baseline.set(privateBaseline)
        detektClasspath.setFrom(configurations.getByName("detekt"))
    }
    tasks.named("detekt") { dependsOn("detektPrivate") }
}
