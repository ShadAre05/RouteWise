plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
    id("com.diffplug.spotless") version "6.25.0"
}

// Code style: ktlint rules (see .editorconfig) run through Spotless.
//   ./gradlew spotlessCheck   checks the style (CI runs it and fails on a violation)
//   ./gradlew spotlessApply   fixes what can be fixed automatically
spotless {
    kotlin {
        target("app/src/**/*.kt")
        ktlint("1.3.1").setEditorConfigPath(rootProject.file(".editorconfig"))
    }
    kotlinGradle {
        target("*.kts", "app/*.kts")
        ktlint("1.3.1").setEditorConfigPath(rootProject.file(".editorconfig"))
    }
}
