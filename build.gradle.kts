// Versions match what Android Studio already cached on the development PC
// (AGP 8.12.0, Gradle 8.13). Kotlin is 2.4: the on-device AI library (LiteRT-LM) is built with it,
// and older Kotlin compilers can't read it.
plugins {
    id("com.android.application") version "8.12.0" apply false
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
    // Code checks (detekt 2 is the line built for Kotlin 2.4).
    id("dev.detekt") version "2.0.0-alpha.7" apply false
}
