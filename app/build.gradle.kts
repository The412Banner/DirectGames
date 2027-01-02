plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.directgames"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.directgames"
        minSdk = 30
        // Android lets an app run programs from its own folder only up to this level.
        targetSdk = 28
        versionCode = 52
        versionName = "0.9.2"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        // Android's public test key, on purpose (see the design document).
        create("test") {
            storeFile = rootProject.file("keystore/testkey.p12")
            storePassword = "android"
            keyAlias = "testkey"
            keyPassword = "android"
            storeType = "pkcs12"
        }
    }
    buildTypes {
        release {
            // Leaves out code nobody uses, 20 MB of it. What is tried is what is handed out.
            val small = providers.gradleProperty("small").isPresent
            isMinifyEnabled = small
            isShrinkResources = small
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("test")
        }
        debug { signingConfig = signingConfigs.getByName("test") }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    // libbannerin.so: the app side of our Direct controller, built in the Bannerlator repo.
    sourceSets["main"].jniLibs.srcDir("prebuilt")
    // assets/ is filled by pack/; the texts in all languages are source.
    sourceSets["main"].assets.srcDir("src/main/text")
    // Wine opens our Vulkan library by its path, so libraries must be real files.
    packaging {
        jniLibs.useLegacyPackaging = true
        // 11 MB for streaming from Xbox alone; who does that gets it then (native/stores/src/shop/xbox/stream.rs, same version).
        jniLibs.excludes += "**/libjingle_peerconnection_so.so"
        // A Windows program (native/ubi); nothing to strip there.
        jniLibs.keepDebugSymbols += "**/libdgubi.so"
        jniLibs.keepDebugSymbols += "**/libdgrockstar.so"
    }
    androidResources { noCompress += listOf("tzst") }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.inputs.dir("../docs/releases"); it.inputs.dir("../pack"); providers.gradleProperty("group").orNull?.split('-')?.let { g -> g.getOrNull(1)?.let { s -> it.systemProperty("screen", s) }; it.filter { if (g[0] == "rest") { excludeTestsMatching("*.HomeTest"); excludeTestsMatching("*.MenuTest") } else includeTestsMatching("*.${g[0]}") } }; it.testLogging.events("passed", "failed"); it.maxHeapSize = "2g"; it.maxParallelForks = 3; it.testLogging.showStandardStreams = false; it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") } } }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.webkit:webkit:1.14.0")
    // Steam's trailers are streams Android's own player cannot read.
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("io.github.webrtc-sdk:android:125.6422.07")
    implementation("com.github.luben:zstd-jni:1.5.7-6@aar")
    implementation("org.tukaani:xz:1.11")
    // Our own HUD, v1.2 (github.com/The412Banner/FusionHUD, GPL-3.0), without its two empty stand-ins for
    // the GPU readers: the real ones are in com.winlator.star.widget.
    implementation(files("libs/fusionhud-1.2-release.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.github.luben:zstd-jni:1.5.7-6")
    testImplementation("org.json:json:20250517")
    // The menus are walked through and looked at without a phone (MenuTest).
    testImplementation(compose)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.16")
}
