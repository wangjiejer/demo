plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.speech.asr"
    compileSdk = 34

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // OkHttp (for cloud API providers)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // JSON
    implementation("org.json:json:20231013")

    // Android Speech (built-in provider)
    implementation("androidx.core:core-ktx:1.12.0")

    // Whisper (on-device, optional) - add JitPack repo in settings.gradle.kts
    // Or download AAR from https://github.com/ggerganov/whisper.cpp and add manually
    // implementation("com.github.ggerganov:whisper.cpp:1.5.4")
}
