import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// İmza anahtarı depoda durmaz; yolu ~/.android/sade-release.properties içinden okunur.
val signingFile = File(System.getProperty("user.home"), ".android/sade-release.properties")
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use(::load) }

android {
    namespace = "io.github.orkuntarlaci.klavye"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "io.github.orkuntarlaci.klavye"
        minSdk = 31
        targetSdk = 37
        versionCode = 5
        versionName = "0.1.4"
        buildConfigField("String", "REPO", "\"${providers.gradleProperty("klavye.repo").get()}\"")
    }

    signingConfigs {
        if (signingFile.exists()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // Çeviri kitaplığının öteki işlemciler için olan kopyaları pakete girmesin.
            ndk { abiFilters += "arm64-v8a" }
        }
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += "x86_64" }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Sözlükler belleğe kopyalanmadan, doğrudan APK içinden okunur.
    androidResources { noCompress += listOf("bin") }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    dependenciesInfo { includeInApk = false }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.recyclerview)
    implementation(libs.autofill)
    implementation(libs.mlkit.translate)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.core.ktx)
    implementation(libs.profileinstaller)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach { testLogging { showStandardStreams = true }; maxHeapSize = "1500m" }
