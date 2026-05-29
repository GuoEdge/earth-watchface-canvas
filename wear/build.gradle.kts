plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.earthwatch.face"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.earthwatch.face"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

configurations.all {
    resolutionStrategy {
        force("com.google.guava:guava:32.1.3-android")
    }
}

dependencies {
    // ── Watch Face core ──
    implementation("androidx.wear.watchface:watchface:1.2.1")
    implementation("androidx.wear.watchface:watchface-guava:1.2.1")
    implementation("androidx.wear.watchface:watchface-complications:1.2.1")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    implementation("androidx.wear.watchface:watchface-data:1.2.1")
    implementation("androidx.wear:wear:1.3.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("com.google.guava:guava:32.1.3-android")

    // ── Google Health Services — accessed via reflection for broad compatibility ──
    // To use compile-time types, add Health Services AAR or use the Maven artifact
    // (HealthServicesProvider falls back to SensorManager automatically).

    // ── Samsung Health Sensor SDK (optional) ──
    // 1. Download AAR from https://developer.samsung.com/health/sensor
    // 2. Place samsung-health-sensor-api.aar in wear/libs/
    // 3. Uncomment the next line:
    // implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
}

// Disable Jacoco for now (avoids build issues in some AGP versions)
android {
    buildFeatures {
        buildConfig = true
    }
}
