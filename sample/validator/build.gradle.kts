// Checks content against the sample's lexicon (lexicon/sample.taskpaper) and Spellbook's schema before it ships:
// `./gradlew :validator:test`. The server runs it before embedding content, so content that fails can't be built in.
plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("io.github.ghosalmartin:spellbook-reactive:0.1.0-SNAPSHOT")
    implementation("com.networknt:json-schema-validator:1.5.1")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    inputs.dir("../content")
    inputs.dir("../pushes")
    inputs.dir("../lexicon")
    testLogging { showStandardStreams = true; events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
