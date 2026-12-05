pluginManagement {
    repositories {
        if (!providers.gradleProperty("coreOnly").isPresent) google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (!providers.gradleProperty("coreOnly").isPresent) google()
        mavenCentral()
        if (!providers.gradleProperty("coreOnly").isPresent) maven { url = uri("https://maven.mozilla.org/maven2/") }
    }
}

rootProject.name = "DeskVR"

include(":core")
// `-PcoreOnly` builds just the pure-Kotlin logic module (used where the Android SDK is unavailable).
if (!providers.gradleProperty("coreOnly").isPresent) {
    include(":app")
}
