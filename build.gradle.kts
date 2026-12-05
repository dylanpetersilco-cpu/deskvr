// Root build file.
// AGP and the Kotlin Gradle Plugin must live in the same (root) classloader, because AGP 9's
// built-in Kotlin support loads Kotlin plugin classes that reference AGP classes.
// `-PcoreOnly` skips AGP so the pure-Kotlin :core module can build where Google's Maven is unreachable.
buildscript {
    repositories {
        if (!project.hasProperty("coreOnly")) google()
        mavenCentral()
    }
    dependencies {
        if (!project.hasProperty("coreOnly")) classpath(libs.android.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
