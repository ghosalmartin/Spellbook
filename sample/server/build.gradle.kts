// A fake backend, standing in for a real server: it makes up a catalogue and a user, and serves the content in
// ../content, the JSON that every screen is computed from. The JSON files are the only source of the content: they
// are embedded as they are, at build time.
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

val content = layout.projectDirectory.dir("../content")
val embedded = layout.buildDirectory.dir("generated/content/kotlin")

val embedContent by tasks.registering {
    // Content is checked against the lexicon and Spellbook's schema before it is built in.
    dependsOn(":validator:test")
    inputs.dir(content)
    outputs.dir(embedded)
    doLast {
        val files = content.asFile.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }
        val entries = files.joinToString(",\n") { f ->
            val text = f.readText().replace("$", "\${'$'}")
            require("\"\"\"" !in text) { "${f.name} holds three quotes in a row, which can't be embedded" }
            "    \"${f.nameWithoutExtension}\" to \"\"\"$text\"\"\""
        }
        val out = embedded.get().file("spellbook/sample/server/Content.kt").asFile
        out.parentFile.mkdirs()
        out.writeText("package spellbook.sample.server\n\n// Generated from ../content at build time: edit the JSON there, not this.\ninternal val content: Map<String, String> = mapOf(\n$entries,\n)\n")
    }
}

kotlin {
    jvmToolchain(17)
    jvm()
    android {
        namespace = "spellbook.sample.server"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 26
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain {
            kotlin.srcDir(embedContent)
            dependencies {
                api(project(":hooks"))
                implementation("io.github.ghosalmartin:anysubscripts:0.1.0-SNAPSHOT")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            }
        }
    }
}
