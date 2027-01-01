// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 AfroPsycho
import java.net.URI
import java.security.MessageDigest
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

// The voice and the engine that runs it are too big for the repository. They are fetched when the
// app is built, and only used when they are exactly the files that were tested.
abstract class FetchFile : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val file: RegularFileProperty

    @TaskAction
    fun fetch() {
        val out = file.get().asFile
        out.parentFile.mkdirs()
        URI(url.get()).toURL().openStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        val digest = MessageDigest.getInstance("SHA-256")
        out.inputStream().use { i ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = i.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val sum = digest.digest().joinToString("") { "%02x".format(it) }
        if (sum != sha256.get()) {
            out.delete()
            throw GradleException("${url.get()} is not the expected file: $sum")
        }
    }
}

val sherpaReleases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
val fetchSpeechEngine by tasks.registering(FetchFile::class) {
    url.set("$sherpaReleases/v1.12.40/sherpa-onnx-static-link-onnxruntime-1.12.40.aar")
    sha256.set("f6c225258b8528ab7537ff92fbb452df4c68d31632c19f45c8ddb9b56eea238d")
    file.set(layout.buildDirectory.file("fetched/sherpa-onnx.aar"))
}
val fetchVoice by tasks.registering(FetchFile::class) {
    url.set("$sherpaReleases/tts-models/vits-piper-tr_TR-fettah-medium.tar.bz2")
    sha256.set("314a9910616fb17be882c77f0bcf76796a1914d4d606f3c984f9094cb9abf1e5")
    file.set(layout.buildDirectory.file("fetched/voice-tr.tar.bz2"))
}
val fetchEnglishVoice by tasks.registering(FetchFile::class) {
    url.set("$sherpaReleases/tts-models/vits-piper-en_US-kristin-medium-int8.tar.bz2")
    sha256.set("16289d7ee8e6b2311a0a0af6531a55f498f82499644a1bb6fddb991fe6fa950c")
    file.set(layout.buildDirectory.file("fetched/voice-en.tar.bz2"))
}
val voiceAssets = layout.buildDirectory.dir("voice-assets")
val unpackVoice by tasks.registering(Sync::class) {
    dependsOn(fetchVoice, fetchEnglishVoice)
    from(tarTree(resources.bzip2(fetchVoice.flatMap { it.file }))) {
        // Of the pronunciation rules, only those for Turkish and for English words in between.
        include("*/*.onnx", "*/tokens.txt", "*/MODEL_CARD")
        include("*/espeak-ng-data/phon*", "*/espeak-ng-data/intonations")
        include("*/espeak-ng-data/tr_dict", "*/espeak-ng-data/en_dict")
        include("*/espeak-ng-data/lang/trk/tr", "*/espeak-ng-data/lang/gmw/en*")
        exclude("**/phondata-manifest")
        eachFile { path = "voice-tr/" + path.substringAfter("/") }
        includeEmptyDirs = false
    }
    // The English voice shares the pronunciation rules with the Turkish one.
    from(tarTree(resources.bzip2(fetchEnglishVoice.flatMap { it.file }))) {
        include("*/*.onnx", "*/tokens.txt", "*/MODEL_CARD")
        eachFile { path = "voice-en/" + path.substringAfter("/") }
        includeEmptyDirs = false
    }
    into(voiceAssets)
}

// The engine that finds routes without internet. Only its native library is taken, for the one kind of
// processor the app runs on, and without the debugging tables that make up most of it.
val fetchRouteEngine by tasks.registering(FetchFile::class) {
    url.set("https://repo1.maven.org/maven2/io/github/rallista/valhalla-mobile/0.6.6/valhalla-mobile-0.6.6.aar")
    sha256.set("60f8b22c822bc06e3bb1c01b76bd3266845660ea056a601a08238a55617fa2a0")
    file.set(layout.buildDirectory.file("fetched/valhalla-mobile.aar"))
}
val routeEngineLibs = layout.buildDirectory.dir("route-engine")
val unpackRouteEngine by tasks.registering(Sync::class) {
    dependsOn(fetchRouteEngine)
    from(zipTree(fetchRouteEngine.flatMap { it.file })) {
        include("jni/arm64-v8a/*.so")
        eachFile { path = path.removePrefix("jni/") }
        includeEmptyDirs = false
    }
    into(routeEngineLibs)
    doLast {
        val ndk = listOf("ANDROID_NDK_LATEST_HOME", "ANDROID_NDK_HOME", "ANDROID_NDK").firstNotNullOfOrNull { System.getenv(it) }
        val strip = ndk?.let { File(it, "toolchains/llvm/prebuilt").walkTopDown().maxDepth(4).firstOrNull { f -> f.name == "llvm-strip" } }
        if (strip == null) {
            logger.warn("No llvm-strip found: the route engine stays very big")
        } else {
            val so = routeEngineLibs.get().file("arm64-v8a/libvalhalla-wrapper.so").asFile
            val done = ProcessBuilder(strip.path, "--strip-unneeded", so.path).inheritIO().start().waitFor()
            if (done != 0) throw GradleException("llvm-strip failed")
        }
    }
}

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

        // The map engine is native code; the head unit is 64-bit ARM.
        ndk { abiFilters += listOf("arm64-v8a") }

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

    sourceSets["main"].assets.srcDir(voiceAssets)
    sourceSets["main"].jniLibs.srcDir(routeEngineLibs)
    // Read straight from the APK, which starts the voice faster.
    androidResources { noCompress += "onnx" }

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
        // Packed native code: a smaller download for a car on mobile data.
        jniLibs.useLegacyPackaging = true
    }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach { dependsOn(unpackVoice) }

tasks.matching { it.name.startsWith("merge") && (it.name.endsWith("JniLibFolders") || it.name.endsWith("NativeLibs")) }
    .configureEach { dependsOn(unpackRouteEngine) }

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

    // All maps. The OpenGL variant, because Vulkan is not dependable on Android 10 head units.
    implementation("org.maplibre.gl:android-sdk-opengl:11.13.5")
    // Answers the map engine from the offline packs. The version the map engine itself uses.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // The Turkish and English voices: sherpa-onnx with ONNX Runtime and espeak-ng inside.
    implementation(files(fetchSpeechEngine.flatMap { it.file }))
    implementation("com.google.zxing:core:3.5.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
