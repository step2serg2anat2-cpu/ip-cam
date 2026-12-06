plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.ipcamtv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.ipcamtv"
        minSdk = 23
        targetSdk = 34
        versionCode = 6
        versionName = "1.3.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // Постоянный ключ подписи: все сборки подписываются одним ключом,
    // поэтому новую версию можно ставить поверх старой без удаления.
    signingConfigs {
        create("shared") {
            storeFile = file("signing/ipcamtv.jks")
            storePassword = "ipcamtv-2026"
            keyAlias = "ipcamtv"
            keyPassword = "ipcamtv-2026"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.videolan.android:libvlc-all:3.6.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.4.1")
}
