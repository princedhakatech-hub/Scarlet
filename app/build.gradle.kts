plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.scarlet.shell"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.scarlet.shell"
        minSdk = 28
        targetSdk = 35
        versionCode = 13
        versionName = "0.0.13"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("SCARLET_KEYSTORE_PATH")
            val ksPass = System.getenv("SCARLET_KEYSTORE_PASSWORD")
            val ksAlias = System.getenv("SCARLET_KEY_ALIAS")
            val ksKeyPass = System.getenv("SCARLET_KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: ksPass
            if (!ksPath.isNullOrBlank() && !ksPass.isNullOrBlank() && !ksAlias.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksKeyPass
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
        }
        release {
            isMinifyEnabled = false
            val releaseConfig = signingConfigs.getByName("release")
            if (releaseConfig.storeFile != null) {
                signingConfig = releaseConfig
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // Zero external runtime dependencies — pure Android framework + native Blood 0.0.28 core!
}
