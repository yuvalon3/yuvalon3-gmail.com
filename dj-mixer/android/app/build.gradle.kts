plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI writes the signing key here from a repository secret, so every build is
// signed with the same key and installs as an update over the previous one.
val releaseKeystore = file("release.jks")
val keystorePassword: String? = System.getenv("KEYSTORE_PASSWORD")

android {
    namespace = "com.djmixer.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.djmixer.app"
        minSdk = 24
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        ndk {
            // phones only: keeps the APK small (Python runtime is per-ABI)
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            if (releaseKeystore.exists() && keystorePassword != null) {
                storeFile = releaseKeystore
                storePassword = keystorePassword
                keyAlias = "djmixer"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false // yt-dlp wrapper uses Jackson reflection
            signingConfig = if (releaseKeystore.exists() && keystorePassword != null)
                signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    // The web app is shared with the desktop version: no copy to keep in sync.
    sourceSets["main"].assets.srcDirs("../../static")

    packaging {
        jniLibs.useLegacyPackaging = true // the bundled Python must be extracted to disk
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
