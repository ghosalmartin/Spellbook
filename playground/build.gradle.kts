plugins {
    kotlin("jvm") version "2.5.0"
    application
}

repositories {
    mavenLocal()
    mavenCentral()
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("io.github.ghosalmartin:spellbook-reactive:0.1.0-SNAPSHOT")
    implementation("io.github.ghosalmartin:anysubscripts:0.1.0-SNAPSHOT")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

application {
    mainClass.set("playground.MainKt")
}

tasks.test {
    // The scenarios print what they measure.
    testLogging { showStandardStreams = true }
}

tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}
