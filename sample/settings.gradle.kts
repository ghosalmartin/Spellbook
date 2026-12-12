// A streaming app on Spellbook, for Android, iOS and desktop: every screen is computed by expressions held in an
// AnySubscripts store, and the app around them is a thin layer of hooks. Not part of the Spellbook build or its CI.
// Needs AnySubscripts in the local Maven repository: run `./gradlew publishToMavenLocal` in an AnySubscripts checkout.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        mavenLocal()
    }
}

rootProject.name = "sample"

// Spellbook itself, built from this checkout.
includeBuild("..")

include(":hooks", ":shared", ":desktopApp", ":androidApp")
