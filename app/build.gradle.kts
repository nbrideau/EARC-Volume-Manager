import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Release signing: from the environment in CI, or keystore.properties locally (gitignored,
// see docs/RELEASING.md). Without either, release builds come out unsigned.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(prop: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotEmpty() } ?: keystoreProps.getProperty(prop)
val releaseStoreFile = signingValue("storeFile", "EARC_KEYSTORE")

android {
    namespace = "io.github.nbrideau.earcvolume"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "io.github.nbrideau.earcvolume"
        // Android 13: the first with getAudioDevicesForAttributes, the only way to see whether
        // media goes to the ARC amp or the TV speakers. The app never touches the speakers (U12).
        minSdk = 33
        targetSdk = 36
        // Bump both for every release; the release workflow checks the tag is v<versionName>.
        versionCode = 3
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = signingValue("storePassword", "EARC_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "EARC_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "EARC_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.zxing.core) // QR codes, offline
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}