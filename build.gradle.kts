plugins {
    kotlin("multiplatform") version "2.0.20"
    `maven-publish`
}

group = "io.github.ghosalmartin"
version = "0.1.0-SNAPSHOT"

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
        // ComputeException is an expect class, so that the JVM can skip its stack trace.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
        }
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
    publications.withType<MavenPublication> {
        pom {
            name.set("Spellbook")
            description.set("Logic carried in data: evaluate {returns} expressions over untyped trees, on every Kotlin platform.")
            url.set("https://github.com/ghosalmartin/Spellbook")
        }
    }
}
