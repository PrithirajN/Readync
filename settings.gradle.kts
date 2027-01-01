pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only for Tesseract4Android, which is published nowhere else.
        maven("https://jitpack.io") { content { includeGroup("cz.adaptech.tesseract4android") } }
    }
}

rootProject.name = "Readync"
include(":app")

// Readync Room (pro): the reading sim as its own app, an extension with no icon. Private code only.
if (file("app/src/private/room-app").exists()) {
    include(":room")
    project(":room").projectDir = file("app/src/private/room-app")
}

// Send to Readync: a small app for a device with Mihon but without Readync (public).
include(":send-app")
