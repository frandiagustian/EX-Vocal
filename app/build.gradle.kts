plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.exvocal.karaoke"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.exvocal.karaoke"
        minSdk = 23
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"

        buildConfigField("String", "GITHUB_OWNER", "\"frandiagustian\"")
        buildConfigField("String", "GITHUB_REPO", "\"EX-Vocal\"")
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.leanback:leanback:1.0.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("com.google.android.material:material:1.12.0")

    // Media3 ExoPlayer for Karaoke video/audio playback & audio track switching
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")

    // Coroutines for async GitHub update checks, downloads, YouTube search, and QR Remote server
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // ZXing core for generating QR Remote & Donation QR codes
    implementation("com.google.zxing:core:3.5.3")
}
