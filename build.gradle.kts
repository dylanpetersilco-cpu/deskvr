// Root build file. Kotlin is declared here so every module shares one Kotlin Gradle Plugin.
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
