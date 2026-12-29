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
        versionCode = 53
        versionName = "1.9.6"
        // Only the Rust engine's bundled .so is shipped; restrict to arm64-v8a
        // and armeabi-v7a for physical Android devices.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    flavorDimensions += "target"
    // Exactly TWO releases/flavours (the only published APKs):
    //  - standard: classic thin bottom bar + mini-player
    //  - glassDock: morphing floating island dock (scroll-adaptive, with a
    //    Player tab; no mini-player)
    // Both ship WITHOUT bundled yt-dlp (no youtubedl-android dependency — the
    // ~110MB CPython/FFmpeg payload is excluded). Downloads use the built-in
    // Rust engine (rusty_ytdl, bundled libtide_ytdl.so, preloaded at startup);
    // yt-dlp is downloaded MANUALLY from the Download section ("Download yt-dlp"
    // button, src/ytmanual) and then available as an engine.
    productFlavors {
        create("standard") {
            dimension = "target"
            applicationId = "com.kugou.android"
            buildConfigField("boolean", "GLASS_DOCK", "false")
        }
        create("glassDock") {
            dimension = "target"
            applicationId = "com.example.tidemusic.glassdock"
            versionNameSuffix = "-glass-dock"
            buildConfigField("boolean", "GLASS_DOCK", "true")
        }
    }

    // Manual-yt-dlp managers (downloaded binary runner) for both flavours.
    sourceSets {
        named("standard") {
            java.srcDir("src/ytmanual/java")
            kotlin.srcDir("src/ytmanual/java")
        }
        named("glassDock") {
            java.srcDir("src/ytmanual/java")
            kotlin.srcDir("src/ytmanual/java")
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
            // yt-dlp Python stdlib payload is ~14MB/ABI and is downloaded
            // manually in-app ("Download yt-dlp"); it is not bundled in the APK.
            // The tiny libpython.so launcher + libqjs.so stay packaged so they
            // run from nativeLibraryDir; only the payload zip is excluded.
            excludes += "**/libpython.zip.so"
            excludes += "**/libffmpeg.zip.so"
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

  // youtubedl-android library ONLY (classes + yt-dlp zipapp resource + tiny
  // native launchers). Its ~14MB/ABI Python stdlib payload (libpython.zip.so)
  // is excluded from packaging and downloaded manually in-app ("Download
  // yt-dlp"), and the ffmpeg payload is not included at all.
  implementation("io.github.junkfood02.youtubedl-android:library:${libs.versions.youtubedl.get()}")
  // FFmpeg AAR for its tiny libffmpeg.so executable (full ffmpeg binary) and
  // libffprobe.so. Its ~35MB/ABI payload (libffmpeg.zip.so) is excluded and
  // downloaded on demand when thumbnail embedding is used.
  implementation("io.github.junkfood02.youtubedl-android:ffmpeg:${libs.versions.youtubedl.get()}")

}
