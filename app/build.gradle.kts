import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// voicebar-e4q6: the Firebase app that brings word of new releases. Its values lie beside the release key, outside
// the repo; without them the build works and only the push is missing.
val firebase = Properties().apply {
    val local = rootProject.file("local.properties")
    val dir = if (local.exists()) Properties().apply { local.inputStream().use { load(it) } }.getProperty("bk.signingDir") else null
    dir?.let { File(it, "firebase.properties") }?.takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.ryderdavid.voicebar"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ryderdavid.voicebar"
        // Exercise native semantic checks without stopping or replacing the user's keyboard.
        if (project.hasProperty("semanticProbe")) applicationIdSuffix = ".semanticprobe"
        // -Pdev: "Voicebar Dev", installed beside the real keyboard under its own id, for trying
        // unfinished work without replacing the keyboard in daily use.
        val dev = project.hasProperty("dev")
        if (dev) { applicationIdSuffix = ".dev"; versionNameSuffix = "-dev" }
        manifestPlaceholders["appLabel"] = if (dev) "Voicebar Dev" else "@string/app_name"
        manifestPlaceholders["imeLabel"] = if (dev) "Voicebar Dev" else "@string/ime_name"
        if (project.hasProperty("keyboardProbe")) testApplicationId = "com.ryderdavid.voicebar.keyboardprobe"
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 37
        versionCode = 316
        versionName = "1.10.166"
        // sherpa-onnx native code: 64-bit ARM phones only (the Fold and every recent phone)
        ndk { abiFilters += "arm64-v8a" }
        for ((name, key) in listOf("fcm_app_id" to "fcm.appId", "fcm_api_key" to "fcm.apiKey", "fcm_project_id" to "fcm.projectId", "fcm_sender_id" to "fcm.senderId"))
            resValue("string", name, "\"${firebase.getProperty(key).orEmpty()}\"")
    }

    // The release key lives outside the repo (on Ryder's Mac at ~/Code/BubbleKeyboard-signing/).
    // Point local.properties at it with bk.signingDir=<folder holding signing.properties>.
    val signing = Properties().apply {
        val local = rootProject.file("local.properties")
        val dir = if (local.exists()) Properties().apply { local.inputStream().use { load(it) } }.getProperty("bk.signingDir") else null
        val f = dir?.let { File(it, "signing.properties") }
        if (f != null && f.exists()) { f.inputStream().use { load(it) }; setProperty("bk.dir", dir) }
    }
    signingConfigs {
        if (signing.getProperty("bk.storeFile") != null) create("bubble") {
            storeFile = File(signing.getProperty("bk.dir"), signing.getProperty("bk.storeFile"))
            storePassword = signing.getProperty("bk.storePassword")
            keyAlias = signing.getProperty("bk.keyAlias")
            keyPassword = signing.getProperty("bk.keyPassword")
        }
    }

    buildTypes {
        release {
            // The opt-in instrumentation harness shares Kotlin/AndroidX classes with the app.
            // Keep their public entry points intact for that build; native libraries are identical.
            isMinifyEnabled = !project.hasProperty("profileNative")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // the permanent release key when it's available, otherwise the (per-machine) debug key
            signingConfig = signingConfigs.findByName("bubble") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        resValues = true
    }

    // Opt-in native probes use the installed release's downloaded models and signing identity.
    // Normal instrumentation tests continue to target debug.
    testBuildType = if (project.hasProperty("profileNative")) "release" else "debug"

    // compress sherpa-onnx's native libraries in the APK (about 30 MB stored, 12 MB packed)
    packaging { jniLibs.useLegacyPackaging = true }
    // the swipe models are copied out of the APK as they are, so they're stored uncompressed
    androidResources { noCompress += "pte" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        // an emulator Gradle sets up itself, for the checks that need real Android (the swipe models
        // in ExecuTorch): ./gradlew pixel6api34DebugAndroidTest
        managedDevices {
            localDevices {
                create("pixel6api34") {
                    device = "Pixel 6"
                    apiLevel = 34
                    systemImageSource = "aosp-atd"
                }
            }
        }
        unitTests.isIncludeAndroidResources = true
        // a fresh JVM per test class keeps Robolectric's native-graphics sandboxes from piling up
        unitTests.all {
            it.forkEvery = 1
            // SpaceTypingFlowTest loads the full lexicon once per test; 1 GB ran out at 47 tests
            it.maxHeapSize = "1536m"
            // the preview/animation renderers are tools, not checks: run them with -Prender
            if (!project.hasProperty("render")) it.exclude("**/Render*Test*")
            // RenderVideoTest films only these scenes (-Pscene=keyboard,swipe)
            if (project.hasProperty("scene")) it.systemProperty("scene", project.property("scene").toString())
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    // voicebar-c1w: the style a password manager draws its inline suggestions in
    implementation("androidx.autofill:autofill:1.1.0")
    // WebSocket streaming to the speech service and HTTPS to the cleanup model
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.msgpack:msgpack-core:0.9.9")
    // word of new releases (voicebar-e4q6); started only when that's wanted
    implementation("com.google.firebase:firebase-messaging:26.0.3")
    // on-device speech (Parakeet, VAD, voiceprint, VoxLock): sherpa-onnx 2.0.1 (Apache 2.0), the official release AAR
    // trimmed to arm64-v8a (sha256 of the original: a8d09d1d…0ee7)
    implementation(files("libs/sherpa-onnx-2.0.1-arm64.aar"))
    // swipe typing: runs FUTO Swipe's models (assets/swipe/); BSD license, with fbjni and SoLoader (Apache 2.0)
    implementation("org.pytorch:executorch-android:1.5.1")
    // offline cleanup: Gemma 4 E2B (downloaded on request) through Google's LiteRT-LM, on the GPU (Apache 2.0)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
    // the settings screen: Jetpack Compose with Material 3 (dynamic color)
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")

    testImplementation(kotlin("test"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // voicebar-h1rk: the tuning settings are read with org.json wherever the code runs, plain JVM tests
    // included, where Android's own org.json is only a stub
    testImplementation("org.json:json:20240303")
}

// Wiktionary's names (how "English", "FYI", "iPhone" are written) are fetched again with a release
// build when they're over 90 days old, and the word list rebuilt from them. It never fails the build:
// offline, or without python3, the current lists stay (scripts/build-lexicon.py says why).
val refreshLexicon = tasks.register<Exec>("refreshLexicon") {
    workingDir = rootDir
    commandLine("sh", "-c", "python3 scripts/build-lexicon.py --refresh 90 || echo 'lexicon: refresh skipped'")
    isIgnoreExitValue = true
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(refreshLexicon) }

// voicebar-bts: a release once shipped without libonnxruntime.so and liblitertlm_jni.so (two Gradle
// runs sharing one build folder), so Parakeet and Gemma couldn't load. A release APK missing any
// native library the models need fails the build instead of reaching the phone.
val releaseApkDir = layout.buildDirectory.dir("outputs/apk/release")
val checkReleaseNativeLibs = tasks.register("checkReleaseNativeLibs") {
    val dir = releaseApkDir
    doLast {
        val needed = listOf("libonnxruntime.so", "libsherpa-onnx-jni.so", "liblitertlm_jni.so", "libexecutorch.so")
        val apks = dir.get().asFile.listFiles { f -> f.extension == "apk" }.orEmpty()
        check(apks.isNotEmpty()) { "no release APK in ${dir.get().asFile}" }
        for (apk in apks) ZipFile(apk).use { zip ->
            val missing = needed.filter { zip.getEntry("lib/arm64-v8a/$it") == null }
            check(missing.isEmpty()) { "${apk.name} is missing ${missing.joinToString()}: rebuild with no other Gradle run in this folder" }
        }
    }
}
// JVM protocol tests cannot detect classes removed by R8. Inspect the actual DEX definitions.
val checkReleaseFish = tasks.register<Exec>("checkReleaseFish") {
    val sdk = androidComponents.sdkComponents.sdkDirectory.get().asFile
    commandLine("sh", rootProject.file("scripts/check-fish-apk.sh"),
        sdk.resolve("cmdline-tools/latest/bin/apkanalyzer"), releaseApkDir.get().asFile)
}
tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(checkReleaseNativeLibs, checkReleaseFish)
}

composeCompiler {
    // the mapping task doesn't survive Gradle's configuration cache here, and we don't ship mappings
    includeComposeMappingFile.set(false)
}
