import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing: reads keystore.properties if present, otherwise falls back to
// the debug key so the project still builds anywhere (CI, a fresh clone, …).
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
// GitHub Actions passes the key through environment variables instead
// (see .github/workflows/android.yml); they win over keystore.properties.
fun signingValue(env: String, prop: String): String? = System.getenv(env) ?: keystoreProps.getProperty(prop)
val releaseStoreFile = System.getenv("ANDROID_KEYSTORE_PATH")?.let { file(it) }
    ?: keystoreProps.getProperty("storeFile")?.let { rootProject.file(it) }
val hasReleaseKey = releaseStoreFile?.exists() == true

android {
    namespace = "com.ahmedsoliman.asmusic"
    compileSdk = 36

    defaultConfig {
        // New app ID: installs beside the old AS Music 3.9 (com.ahmedsoliman.asmusic)
        // instead of replacing it. The code namespace above stays the same.
        applicationId = "com.ahmedsoliman.asmusic4"
        minSdk = 24
        targetSdk = 36
        // CI sets VERSION_CODE (100 + run number) so every GitHub build is
        // newer than the 3.9 Arena build (30) and installs as an update.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 30
        versionName = "4.0"
        // The studio's engine comes as machine code for every kind of processor. Phones are
        // arm; the virtual phone in CI is a PC and asks for its own kind (TARAB_ABI).
        ndk { abiFilters += (System.getenv("TARAB_ABI") ?: "arm64-v8a,armeabi-v7a").split(",") }
    }

    signingConfigs {
        // Fallback key committed to the repo so every GitHub build is signed the
        // same way and installs as an update of the previous one, with no
        // secrets to set up. Repository secrets (see BUILDING.md) replace it.
        create("ci") {
            storeFile = file("ci-signing.keystore")
            storePassword = "asmusic-ci"
            keyAlias = "asmusic-ci"
            keyPassword = "asmusic-ci"
        }
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = signingValue("ANDROID_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("ANDROID_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("ANDROID_KEY_PASSWORD", "keyPassword")
                // v2/v3 cover every device this app supports (Android 7.0+).
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // Drops unused library code and lets the compiler inline across it: smaller
            // app, faster start. Names are kept (see proguard-rules.pro) so crash reports
            // stay readable.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Your own key from repository secrets or keystore.properties if
            // present, otherwise the committed CI key.
            signingConfig =
                if (hasReleaseKey) signingConfigs.getByName("release")
                else signingConfigs.getByName("ci")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipe Extractor uses newer Java classes than Android 7 to 12 have
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        // squeezed inside the APK: 13 MB to download instead of 31
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "META-INF/*.version",
            "kotlin/**",
            "DebugProbesKt.bin"
        )
    }
    testOptions {
        // core logic tests run on the plain JVM; Android calls return defaults there
        unitTests.isReturnDefaultValues = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    // songs that come in pieces (SoundCloud, and YouTube when it cuts the plain file)
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    // Chromecast / Google TV / Nest & Cast speakers (CastPlayer + device discovery)
    implementation("androidx.media3:media3-cast:1.4.1")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.zxing:core:3.5.3")
    // Gets a song's audio address on the phone itself (core/DeviceExtractor.kt). GPL-3.0.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    // Runs the trained network that separates voice and music on the phone (core/Studio.kt)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    // Installs baseline-prof.txt, so screens are compiled before their first use
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    testImplementation("junit:junit:4.13.2")
    // Android's own org.json is a stub in local unit tests (SpotifyParse uses it)
    testImplementation("org.json:json:20240303")
}
