plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.energyops.arcore"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.energyops.arcore"
        minSdk = 24
        targetSdk = 35
        versionCode = 49
        versionName = "0.10.39"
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
    implementation("com.google.ar:core:1.45.0")
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
}
