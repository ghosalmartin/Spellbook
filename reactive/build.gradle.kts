plugins {
    kotlin("multiplatform")
    `maven-publish`
}

group = rootProject.group
version = rootProject.version

repositories {
    mavenCentral()
}

kotlin {
    explicitApi()
    jvmToolchain(17)

    jvm()
    iosArm64()
    iosSimulatorArm64()
    macosArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":"))
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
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
            name.set("Spellbook Reactive")
            description.set("The from, http and socket keywords: Spellbook expressions that read a store and the network, and recompute when what they read changes.")
            url.set("https://github.com/ghosalmartin/Spellbook")
        }
    }
}
