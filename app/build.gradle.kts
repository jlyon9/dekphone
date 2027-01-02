plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Created by tools/make_key.sh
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
        versionCode = 10
        versionName = "0.3.1"
        resourceConfigurations += "en"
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
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { it.maxHeapSize = "3g"; it.maxParallelForks = 2 }
    }
}

dependencies {
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
