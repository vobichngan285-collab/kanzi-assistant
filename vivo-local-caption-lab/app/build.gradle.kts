plugins {
    id("com.android.application")
}
android {
    namespace = "com.vobich.bluestar.vivolocalcaption"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.vobich.bluestar.vivolocalcaption"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
}
