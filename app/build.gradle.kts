import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.reelzkm.panel"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.reelzkm.panel"
        minSdk = 23
        targetSdk = 34
        versionCode = 30
        versionName = "30"
    }

    signingConfigs {
        create("panel") {
            storeFile = File(rootDir, "panel.jks")
            storePassword = "reelzkm-panel"
            keyAlias = "panel"
            keyPassword = "reelzkm-panel"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("panel")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
