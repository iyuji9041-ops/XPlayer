import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.Shyam.xplayer"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.zaswix.xplayer"
        minSdk = 26
        targetSdk = 37
        versionCode = 10
        versionName = "1.7.0"

        ndk {
            abiFilters.clear()
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a"))
        }

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    flavorDimensions += "edition"
    productFlavors {
        create("downloader") {
            dimension = "edition"
            applicationId = "com.xplayer.play"
            buildConfigField("boolean", "HAS_DOWNLOADER", "true")
        }
        create("playerOnly") {
            dimension = "edition"
            applicationId = "com.zaswix.xplayer"
            buildConfigField("boolean", "HAS_DOWNLOADER", "false")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        viewBinding = true
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.cardview)
    implementation(libs.androidx.media)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // LibVLC video & audio engine
    implementation(libs.libvlc.all)

    // Media thumbnails & metadata
    implementation(libs.glide)
    implementation(libs.fmmr.core)
    implementation(libs.fmmr.native)

    // yt-dlp & FFmpeg native runtime (Downloader Edition only)
    "downloaderImplementation"(libs.youtubedl.library)
    "downloaderImplementation"(libs.youtubedl.common)
    "downloaderImplementation"(libs.youtubedl.ffmpeg)
    "downloaderImplementation"(libs.okhttp)

    // Jetpack Compose
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.compose)

    implementation(libs.kotlinx.coroutines.android)
}
