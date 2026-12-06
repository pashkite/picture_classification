plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "photosort.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "photosort.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.0"
        // onnxruntime ships native code; modern phones only need arm64.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // models/assets is filled by scripts/fetch_models.sh (not committed).
    sourceSets["main"].assets.srcDir(rootProject.file("models/assets"))
    androidResources { noCompress += "onnx" }

    // A fixed debug key: CI runners otherwise make a new one per build, and an APK
    // signed with a different key cannot update the installed app (data is lost
    // on reinstall). Debug-only, for this personal sideloaded app.
    signingConfigs {
        getByName("debug") {
            storeFile = file("signing/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

val checkModel by tasks.registering {
    doLast {
        check(rootProject.file("models/assets/mobileclip_s0_vision.onnx").isFile) {
            "Model missing: run scripts/fetch_models.sh"
        }
    }
}
tasks.named("preBuild") { dependsOn(checkModel) }

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.10.3")
}
