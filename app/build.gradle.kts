plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

android {
    namespace = "com.example.tidemusic"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.example.tidemusic"
        minSdk = 26
        targetSdk = 36
        versionCode = 49
        versionName = "1.9.2"
        // youtubedl-android bundles native binaries; restrict to arm64-v8a and armeabi-v7a for physical Android devices to keep APK size ~125MB.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    flavorDimensions += "target"
    productFlavors {
        // Normal build: classic thin bottom bar.
        create("standard") {
            dimension = "target"
            applicationId = "com.kugou.android"
            buildConfigField("boolean", "GLASS_DOCK", "false")
            buildConfigField("boolean", "HAS_YTDLP", "true")
        }
        create("spotifyExtension") {
            dimension = "target"
            applicationId = "com.spotify.music"
            versionNameSuffix = "-spotify-extension"
            buildConfigField("boolean", "GLASS_DOCK", "false")
            buildConfigField("boolean", "HAS_YTDLP", "true")
        }
        // Glass-dock build: SAME app, but the bottom navigation is a floating,
        // translucent, 3D-lifted dock (Nuvio-style pill) instead of the thin bar.
        // Distinct applicationId so both APKs can be installed side by side.
        create("glassDock") {
            dimension = "target"
            applicationId = "com.example.tidemusic.glassdock"
            versionNameSuffix = "-glass-dock"
            buildConfigField("boolean", "GLASS_DOCK", "true")
            buildConfigField("boolean", "HAS_YTDLP", "true")
        }
        // Slim builds: NO bundled yt-dlp (no youtubedl-android dependency — drops
        // the CPython + FFmpeg payload, ~110MB). Downloads use only the built-in
        // Rust engine (rusty_ytdl, libtide_ytdl.so), ready automatically at
        // startup; yt-dlp is available manually via the full build. Same UI/dock
        // choice as their full counterparts, distinct package ids.
        create("standardSlim") {
            dimension = "target"
            applicationId = "com.kugou.android.slim"
            versionNameSuffix = "-slim"
            buildConfigField("boolean", "GLASS_DOCK", "false")
            buildConfigField("boolean", "HAS_YTDLP", "false")
        }
        create("glassDockSlim") {
            dimension = "target"
            applicationId = "com.example.tidemusic.glassdock.slim"
            versionNameSuffix = "-glass-dock-slim"
            buildConfigField("boolean", "GLASS_DOCK", "true")
            buildConfigField("boolean", "HAS_YTDLP", "false")
        }
    }

    // Full flavours compile the real yt-dlp managers from src/ytfull;
    // slim flavours compile API-identical stubs from src/ytslim instead.
    sourceSets {
        named("standard") {
            java.srcDir("src/ytfull/java")
            kotlin.srcDir("src/ytfull/java")
        }
        named("spotifyExtension") {
            java.srcDir("src/ytfull/java")
            kotlin.srcDir("src/ytfull/java")
        }
        named("glassDock") {
            java.srcDir("src/ytfull/java")
            kotlin.srcDir("src/ytfull/java")
        }
        named("standardSlim") {
            java.srcDir("src/ytslim/java")
            kotlin.srcDir("src/ytslim/java")
        }
        named("glassDockSlim") {
            java.srcDir("src/ytslim/java")
            kotlin.srcDir("src/ytslim/java")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.service)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.foundation)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Media3 — playback engine, media session, lock-screen/notification controls
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.session)
  implementation(libs.androidx.media3.ui)
  implementation(libs.androidx.media3.common)
  // AndroidX Media (legacy MediaSessionCompat & NotificationCompat.MediaStyle matching VLC)
  implementation("androidx.media:media:1.8.0")

  // Room
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  // Coil 3 — image loading + artwork decode/caching
  implementation(libs.coil.compose)

  // youtubedl-android — yt-dlp downloader (library + ffmpeg for --extract-audio).
  // FULL flavours only: slim flavours exclude this dependency entirely (they use
  // the built-in Rust engine + ytslim stubs), dropping ~110MB of CPython/FFmpeg.
  val youtubedlLib = "io.github.junkfood02.youtubedl-android:library:${libs.versions.youtubedl.get()}"
  val youtubedlFfmpeg = "io.github.junkfood02.youtubedl-android:ffmpeg:${libs.versions.youtubedl.get()}"
  listOf("standard", "spotifyExtension", "glassDock").forEach { flavor ->
      add("${flavor}Implementation", youtubedlLib)
      add("${flavor}Implementation", youtubedlFfmpeg)
  }
}
