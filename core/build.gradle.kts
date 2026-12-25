plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Pure-Kotlin domain/provider/safety core module.
// Strictly ZERO android.* imports allowed under src/main/kotlin/com/slidex/core
// so this module can be lifted into Kotlin Multiplatform (iOS) in the future.
android {
    namespace = "com.slidex.core"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.1")
}
