import java.io.File
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.example.augmented_reality"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.koreanlipsync.ar"
        // 템플릿 minSdk 36은 Android 16 전용이라 일반 스마트폰에 설치되지 않는다.
        // CameraX, ML Kit Face Detection, SpeechRecognizer는 API 26에서 동작한다.
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.2-experimental"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation("com.google.mediapipe:tasks-vision:0.10.21")
    implementation("com.google.ai.edge.litert:litert:1.0.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.datastore.preferences)
    implementation(libs.concurrent.futures.ktx)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

// Same official model URL as MediaPipe's Android sample. Download once on first build.
val faceModel = layout.projectDirectory.file("src/main/assets/face_landmarker.task").asFile
val fetchFaceModel by tasks.registering {
    outputs.file(faceModel)
    doLast {
        if (faceModel.exists() && faceModel.length() == 3758596L) return@doLast
        faceModel.parentFile.mkdirs()
        val temp = File(faceModel.parentFile, "face_landmarker.task.part")
        try {
            val connection = URI("https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task").toURL().openConnection()
            connection.connectTimeout = 20000
            connection.readTimeout = 60000
            connection.getInputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.length() == 3758596L) { "Face Landmarker model size mismatch" }
            temp.copyTo(faceModel, overwrite = true)
        } catch (e: Exception) {
            throw GradleException("Face Landmarker model download failed. Run: bash tools/fetch_model.sh", e)
        } finally { temp.delete() }
    }
}
tasks.named("preBuild") { dependsOn(fetchFaceModel) }
