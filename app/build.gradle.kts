plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The signing key lives outside the repo. See tools/make_key.sh.
val keyDir = File(System.getProperty("user.home"), ".config/dekphone")
val keyStoreFile = File(keyDir, "release.p12")

android {
    namespace = "io.github.jlyon9.dekphone"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "io.github.jlyon9.dekphone"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }
    signingConfigs {
        if (keyStoreFile.exists()) create("release") {
            val pass = File(keyDir, "pass.txt").readText().trim()
            storeFile = keyStoreFile
            storePassword = pass
            keyAlias = "release"
            keyPassword = pass
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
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
