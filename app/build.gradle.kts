plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.terminator.autovpnhapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.terminator.autovpnhapp"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // Use the persistent signing key for debug APKs when supplied by CI.
    // Local builds without these environment variables keep the standard debug key.
    val stableKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    if (!stableKeystorePath.isNullOrBlank()) {
        signingConfigs {
            create("stable") {
                storeFile = file(stableKeystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (!stableKeystorePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("stable")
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
}
