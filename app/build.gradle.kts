import java.net.URI

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.deskvr"
    // GeckoView 161 and Compose 1.13 need Android API 37.2 (a minor SDK release) to compile against.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.deskvr"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
        // Galaxy S21-S23 are 64-bit ARM; keeping one ABI keeps GeckoView's size down.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Release signing: a persistent keystore that is never committed. CI passes it through
    // environment variables (GitHub secrets); locally put it at keystore/deskvr-release.jks and set
    // DESKVR_KEYSTORE_PASSWORD. Without it, release builds fall back to the debug key (logged).
    signingConfigs {
        // Debug builds: one fixed, public debug key in the repo (password "android", like Android's own
        // debug key), so every CI build can be installed over the last one. Before this each CI runner made
        // a new debug key and every update needed an uninstall, which wiped the pairing and settings.
        // Not secret and not for release.
        getByName("debug") {
            storeFile = file("debug-signing/deskvr-debug.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val ks = System.getenv("DESKVR_KEYSTORE")?.takeIf { it.isNotBlank() && File(it).exists() }
                ?: rootProject.file("keystore/deskvr-release.jks").takeIf { it.exists() }?.path
            val pw = System.getenv("DESKVR_KEYSTORE_PASSWORD")
            if (ks != null && !pw.isNullOrBlank()) {
                storeFile = File(ks)
                storePassword = pw
                keyAlias = System.getenv("DESKVR_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "deskvr"
                keyPassword = System.getenv("DESKVR_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: pw
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Without the keystore the release APK is left UNSIGNED (app-release-unsigned.apk) rather than
            // signed with a throwaway debug key, which would cause "App not installed" on the next update.
            val rel = signingConfigs.getByName("release")
            signingConfig = if (rel.storeFile != null) rel else null.also {
                println("DeskVR: no release keystore found; release APK will be unsigned")
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        // Reported in the HTML/XML report; only real errors fail the build.
        warningsAsErrors = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // DeX mode's helper (runs with shell rights through Shizuku) is reached over an AIDL interface.
        aidl = true
    }

    androidResources {
        // The MediaPipe model must stay uncompressed so it can be memory-mapped.
        noCompress += "task"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)

    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.geckoview)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.arcore)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // Jarvis: offline speech (Vosk, brings JNA 5.18.1 as an aar) and its English model.
    implementation(libs.vosk.android)
    implementation(libs.vosk.model.en)

    testImplementation(libs.junit)
}

// ---------------------------------------------------------------------------------------------
// Downloads the MediaPipe hand landmark model into assets/ (once). URLs from the official
// MediaPipe Hand Landmarker guide (Google storage); the second is a Hugging Face mirror of the same model.
// ---------------------------------------------------------------------------------------------
val handModelFile = layout.projectDirectory.file("src/main/assets/hand_landmarker.task").asFile
val downloadHandModel = tasks.register("downloadHandModel") {
    description = "Downloads hand_landmarker.task for MediaPipe."
    val target = handModelFile
    outputs.file(target)
    doLast {
        if (target.exists() && target.length() > 1_000_000) return@doLast
        target.parentFile.mkdirs()
        val urls = listOf(
            "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task",
            "https://huggingface.co/litert-community/MediaPipe-HandLandmarker-Full/resolve/main/hand_landmarker.task",
        )
        var lastError: Exception? = null
        for (u in urls) {
            try {
                val tmp = File(target.parentFile, target.name + ".part")
                URI(u).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (tmp.length() < 1_000_000) throw IllegalStateException("Model too small (${tmp.length()} bytes) from $u")
                tmp.renameTo(target)
                println("Downloaded hand model from $u (${target.length()} bytes)")
                return@doLast
            } catch (e: Exception) {
                lastError = e
                println("Hand model download failed from $u: ${e.message}")
            }
        }
        throw GradleException("Could not download hand_landmarker.task. Download it manually into app/src/main/assets/. Last error: ${lastError?.message}")
    }
}
tasks.named("preBuild") { dependsOn(downloadHandModel) }
