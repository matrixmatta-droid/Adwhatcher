plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.adwatcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.adwatcher"
        minSdk = 29
        targetSdk = 34
        versionCode = 11
        versionName = "1.10"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("adwatcher.keystore")
            storePassword = "adwatcher123"
            keyAlias = "adwatcher"
            keyPassword = "adwatcher123"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
}
