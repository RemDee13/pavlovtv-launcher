import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing is optional. Put a keystore.properties file in the project root
// (it is git-ignored) or pass the same values as environment variables in CI:
//   storeFile=/path/to/release.jks
//   storePassword=...
//   keyAlias=...
//   keyPassword=...
val signingProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
    System.getenv("PAVLOVTV_STORE_FILE")?.let { setProperty("storeFile", it) }
    System.getenv("PAVLOVTV_STORE_PASSWORD")?.let { setProperty("storePassword", it) }
    System.getenv("PAVLOVTV_KEY_ALIAS")?.let { setProperty("keyAlias", it) }
    System.getenv("PAVLOVTV_KEY_PASSWORD")?.let { setProperty("keyPassword", it) }
}
val hasReleaseSigning = signingProps.getProperty("storeFile")?.let { file(it).exists() } == true

android {
    namespace = "io.github.remdee13.pavlovtv"
    // The newer AndroidX libraries compile only against Android 17 (37.1 or later). targetSdk stays
    // at 35, so the app keeps the runtime behavior it was tested with.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.remdee13.pavlovtv"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.8.1"
    }

    androidResources {
        localeFilters += listOf("en", "ru", "es", "tr", "de", "fr", "pt")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// AGP 9 compiles Kotlin itself (built-in Kotlin): the options live in the top-level kotlin block.
kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.icons.extended)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.jsoup)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
