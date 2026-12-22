import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionFile = rootProject.file("VERSION")
val rawVersion = if (versionFile.exists()) {
    versionFile.readLines().firstOrNull { it.trim().matches(Regex("\\d+\\.\\d+\\.\\d+")) }?.trim() ?: "1.1.0"
} else {
    "1.1.0"
}
val versionParts = rawVersion.split(".").map { it.toIntOrNull() ?: 0 }
val computedVersionCode = (versionParts.getOrElse(0) { 1 } * 10000) +
    (versionParts.getOrElse(1) { 0 } * 100) +
    versionParts.getOrElse(2) { 0 }

android {
    namespace = "com.audiophile.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.audiophile.player"
        minSdk = 29
        targetSdk = 35
        versionCode = computedVersionCode.coerceAtLeast(1)
        versionName = rawVersion
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH") ?: "${rootProject.projectDir}/release.jks"
            val ksFile = File(ksPath)
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "audiophile123"
                keyAlias = System.getenv("KEY_ALIAS") ?: "audiophile"
                keyPassword = System.getenv("KEY_PASSWORD") ?: "audiophile123"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val relSigning = signingConfigs.getByName("release")
            signingConfig = if (relSigning.storeFile != null && relSigning.storeFile!!.exists()) {
                relSigning
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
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
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-session:1.7.1")
}
