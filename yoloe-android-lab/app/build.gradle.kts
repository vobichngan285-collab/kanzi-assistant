plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.vobich.bluestar.yoloelab"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.vobich.bluestar.yoloelab.v006"
        minSdk = 28
        targetSdk = 35
        versionCode = 6
        versionName = "0.0.6"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    androidResources { noCompress += "onnx" }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("org.opencv:opencv:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
