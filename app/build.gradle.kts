plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dosbil.ecakombi"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dosbil.ecakombi"
        minSdk = 24
        targetSdk = 34
        versionCode = 6
        versionName = "2.0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Kolay kurulum için debug imzası
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// Orijinal uygulamadaki socket istemcisi (Engine.IO v3)
dependencies {
    implementation("io.socket:socket.io-client:1.0.2") {
        exclude(group = "org.json", module = "json")
    }
}
