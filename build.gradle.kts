plugins {
    kotlin("multiplatform") version "2.5.0"
    `maven-publish`
}

// On JitPack, published as com.github.ghosalmartin.Spellbook, at the version of the tag or commit it builds; otherwise as
// io.github.ghosalmartin, for the local Maven repository and builds beside this one.
val jitpack = System.getenv("JITPACK") == "true"
group = if (jitpack) "com.github.ghosalmartin.Spellbook" else "io.github.ghosalmartin"
// RELEASE_VERSION is set by the release job, as 1.2.3, to publish that version to GitHub Packages.
version = System.getenv("RELEASE_VERSION") ?: System.getenv("VERSION")?.takeIf { jitpack } ?: "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

kotlin {
    explicitApi()
    jvmToolchain(17)

    jvm()
    iosArm64()
    iosSimulatorArm64()
    macosArm64 {
        // An optimised test binary for the benchmark, which the debug test build would misrepresent:
        // BENCHMARK=true build/bin/macosArm64/benchReleaseTest/bench.kexe --ktest_filter='*Benchmark*'
        binaries.test("bench", listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.RELEASE))
    }

    compilerOptions {
        // StacklessException is an expect class, so that the JVM can skip its stack trace.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            // Checks the generated schema with an independent JSON Schema implementation.
            implementation("com.networknt:json-schema-validator:1.5.1")
        }
    }
}

publishing {
    // GitHub Packages, where the release job publishes each version: see .github/release.sh.
    repositories {
        maven("https://maven.pkg.github.com/ghosalmartin/Spellbook") {
            name = "GitHubPackages"
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
    publications.withType<MavenPublication> {
        pom {
            name.set("Spellbook")
            description.set("Logic carried in data: evaluate {returns} expressions over untyped trees, on every Kotlin platform.")
            url.set("https://github.com/ghosalmartin/Spellbook")
        }
    }
}
