plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.capturecore.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.capturecore.app"
        minSdk = 28
        // 33, not 34: on Android 14+ apps targeting 34 must ask for screen capture again for every capture session.
        targetSdk = 33
        // Each GitHub build gets its own number, shown in the app.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = maxOf(1, build)
        versionName = "build $build"
    }

    // A fixed key, so each new build installs over the previous one.
    signingConfigs {
        create("core") {
            storeFile = file("core.keystore")
            storePassword = "corecore"
            keyAlias = "core"
            keyPassword = "corecore"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("core") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("core")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
