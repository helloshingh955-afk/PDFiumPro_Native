plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.abhishek.pdfiumpro"
    compileSdk = 34
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.abhishek.pdfiumpro"
        minSdk = 24
        targetSdk = 34
        versionCode = 6
        versionName = "3.1-pro"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17 -O2 -Wall"
                arguments += "-DANDROID_STL=c++_static"
            }
        }
    }

    val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
    val ksFile = if (!ksPath.isNullOrBlank()) file(ksPath) else null
    val hasFixedKs = ksFile != null && ksFile.exists()

    signingConfigs {
        if (hasFixedKs) {
            create("fixedKey") {
                storeFile = ksFile
                storePassword = System.getenv("ANDROID_KEYSTORE_PASS") ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASS") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (hasFixedKs) signingConfig = signingConfigs.getByName("fixedKey")
        }
        release {
            isMinifyEnabled = false
            if (hasFixedKs) signingConfig = signingConfigs.getByName("fixedKey")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }
}
