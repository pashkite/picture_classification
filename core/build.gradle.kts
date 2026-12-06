import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

val onnxRuntime = "1.20.0"

dependencies {
    // The app supplies onnxruntime-android, which has the same Java API.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:$onnxRuntime")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:$onnxRuntime")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // Model tests run only when scripts/fetch_models.sh has downloaded the model.
    systemProperty("photosort.model", rootProject.file("models/assets/mobileclip_s0_vision.onnx").absolutePath)
}
