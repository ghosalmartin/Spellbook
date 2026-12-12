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

// The framework: Spellbook's client, a handful of primitives, and components drawn from templates in content.
include(":hooks")
// A fake backend standing in for a real server: data, and the content in content/.
include(":server")
// Checks content against the lexicon in lexicon/ and Spellbook's schema.
include(":validator")
// The app, which only puts the framework together, and its platforms.
include(":shared", ":desktopApp", ":androidApp")
