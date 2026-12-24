// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
import java.time.LocalDate

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}

val repoUrl: String = providers.gradleProperty("repoUrl").get()
// The release workflow passes the tag as -PversionName=1.2.3 and the run number as -PversionCode=N.
val appVersionName: String = providers.gradleProperty("versionName")
    .orElse(providers.gradleProperty("appVersionName")).get()
val appVersionCode: Int = providers.gradleProperty("versionCode")
    .orElse(providers.gradleProperty("appVersionCode")).get().toInt()
val buildDate: String = providers.environmentVariable("BUILD_DATE").orElse(LocalDate.now().toString()).get()

android {
    namespace = "io.github.afropsycho.bydtriptracker"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.afropsycho.bydtriptracker"
        // DiLink 3 runs Android 10 (API 29). targetSdk stays at 29 so the app behaves like on the car.
        minSdk = 29
        targetSdk = 29
        versionCode = appVersionCode
        versionName = appVersionName

        // The map engine is native code; head units and phones with Android 10 are ARM.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }

        buildConfigField("String", "REPO_URL", "\"$repoUrl\"")
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
    }

    signingConfigs {
        val ksPath = providers.environmentVariable("KEYSTORE_FILE").orNull
        if (ksPath != null && file(ksPath).exists()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Signed with the project key when the secrets exist, otherwise left to the workflow to handle.
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        // targetSdk 29 is deliberate (see above), and lint would flag it as expired.
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation(project(":core"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    kapt("androidx.room:room-compiler:$room")

    implementation("org.osmdroid:osmdroid-android:6.1.18")
    // The navigation map. The OpenGL variant, because Vulkan is not dependable on Android 10 head units.
    implementation("org.maplibre.gl:android-sdk-opengl:11.13.5")
    implementation("com.google.zxing:core:3.5.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
