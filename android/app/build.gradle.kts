plugins {
    id("com.android.application")
}

android {
    namespace = "org.photoall.film"
    compileSdk = 36
    // The same debug key the released APKs have always used (a new key would stop updates),
    // signed with v1 (JAR) as well as v2/v3: some phones' installers and security scanners look
    // only for the META-INF signature files and call a v2-only APK unsigned.
    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "org.photoall.film"
        minSdk = 29
        targetSdk = 36
        versionCode = 167
        versionName = "0.5.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    // Independent sideload target for debug; release keeps production package id and stable signing key.
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".integration"
            versionNameSuffix = "-integration"
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    buildFeatures { buildConfig = true }
    lint { checkReleaseBuilds = false }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Compress DEX and native libraries inside the APK (lossless; shrinks APK by ~13 MB with zero runtime loss)
    packaging {
        dex { useLegacyPackaging = true }
        jniLibs { useLegacyPackaging = true }
    }

    // rgbz files are already deflated (tools/pack_luts.py); .lut is streamed via AAsset_read so APK zip can compress it
    androidResources { noCompress += listOf("rgbz") }
}

dependencies {
    implementation(files("heifwriter.jar"))
    val camerax = "1.6.2" // 1.5+ for RAW (DNG) capture
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.activity:activity:1.10.1")
    // reading a shared preset's QR code in the app (Apache-2.0, github.com/zxing/zxing)
    implementation("com.google.zxing:core:3.5.3")
}
