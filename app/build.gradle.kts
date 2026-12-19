plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.muselee.harkplayer"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.muselee.harkplayer"
        minSdk = 26
        targetSdk = 37
        versionCode = 35
        versionName = "0.8.25"
        // Phones are arm64; keeps the APK small (mpv + FFmpeg are native libraries).
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=none") } }
    }

    // Lossless MKV remuxer (static FFmpeg built by .github/scripts/build-ffmpeg.sh).
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // One fixed key so every new APK installs over the old one (no uninstall needed).
    // shortcut: key is in this public repo, fine for personal debug builds; use a private key before publishing.
    signingConfigs {
        create("hark") {
            storeFile = file("hark-debug.p12")
            storeType = "pkcs12"
            storePassword = "harkplayer"
            keyAlias = "hark"
            keyPassword = "harkplayer"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("hark")
        }
        // The APK for the phone: not debuggable (Compose runs much faster than in debug), same key and
        // applicationId as debug, so it installs over a debug build without uninstalling.
        // No R8: spiders (jar / JS) reach app and library classes by reflection, which shrinking would break.
        release {
            signingConfig = signingConfigs.getByName("hark")
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        // Build must not fail on style warnings; real errors still fail.
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // Installs the Compose / library baseline profiles so lists and transitions are precompiled on the phone.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg)
    implementation(libs.libmpv)

    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.quickjs.android)
    implementation(libs.jsoup)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
