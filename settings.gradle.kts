plugins {
    // Downloads the JDK the toolchain asks for when it isn't installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "spellbook"

// The reactive `from` keyword, which streams values from a store, kept apart so that the core depends on nothing.
include(":reactive")
project(":reactive").name = "spellbook-reactive"
