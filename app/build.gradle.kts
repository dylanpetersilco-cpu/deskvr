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
        versionCode = 1
        versionName = "0.1.0"
        // Galaxy S21-S23 are 64-bit ARM; keeping one ABI keeps GeckoView's size down.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
