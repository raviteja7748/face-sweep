plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.facesweep"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.facesweep"
        minSdk = 31
        targetSdk = 35
        versionCode = 5
        versionName = "0.4.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { compose = true }
    androidResources { noCompress += "task" }

    buildTypes {
        release {
            // Use the standard development signature only for updates to the personal test APK.
            if (providers.gradleProperty("faceSweepPersonalUpdate").orNull == "true") {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.camera:camera-video:1.4.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.21") {
        exclude(group = "com.google.auto.value", module = "auto-value")
    }
    implementation("net.lingala.zip4j:zip4j:2.11.6")
    testImplementation("junit:junit:4.13.2")
}
