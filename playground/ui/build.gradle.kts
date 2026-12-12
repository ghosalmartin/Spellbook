plugins {
    kotlin("jvm")
    id("org.jetbrains.compose") version "1.13.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

repositories {
    mavenLocal()
    mavenCentral()
    google()
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":"))
    implementation("io.github.ghosalmartin:spellbook-reactive:0.1.0-SNAPSHOT")
    implementation("io.github.ghosalmartin:anysubscripts:0.1.0-SNAPSHOT")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
}

compose.desktop {
    application {
        mainClass = "playground.ui.UiKt"
    }
}
