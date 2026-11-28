plugins {
    id("com.android.application") version "9.5.3" apply false
    // Kotlin support is built into the Android plugin since AGP 9; the Compose
    // compiler plugin's version is what selects the Kotlin version.
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
