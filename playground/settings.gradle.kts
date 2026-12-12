// A playground for Spellbook: fake but realistic data, chained through the store, to exercise the whole stack.
// Not part of the Spellbook build or its CI. Needs AnySubscripts in the local Maven repository:
// run `./gradlew publishToMavenLocal` in an AnySubscripts checkout first.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "playground"

// Spellbook itself, built from this checkout.
includeBuild("..")

// A desktop window onto the playground: `./gradlew :ui:run`.
include(":ui")
