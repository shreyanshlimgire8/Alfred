import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// CI provides the signing key through environment variables. Without them (local builds)
// the release build is simply unsigned.
val keystorePath: String? = System.getenv("ALFRED_KEYSTORE_PATH")

android {
    namespace = "com.alfred.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.alfred.app"
        minSdk = 26
        targetSdk = 35
        // Must increase with every build so a new APK can be installed over the old one.
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "0.4.0"

        // The speech engine ships native libraries; every modern phone is arm64, so keep only that.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ALFRED_KEYSTORE_PASSWORD")
                keyAlias = "alfred"
                keyPassword = System.getenv("ALFRED_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking: a release build is much smoother than a debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Fonts and the icon picture are prepared before anything reads the resources.
val fetchAssets by tasks.registering(Exec::class) {
    commandLine("bash", rootProject.file("../scripts/fetch-assets.sh").absolutePath)
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchAssets) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // sherpa-onnx (speech recognition, voice detection, speech synthesis). Pinned and checksum-verified
    // by CI, which downloads it into libs/. For a local build, put sherpa-onnx-2.0.3.aar there yourself.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation("org.apache.commons:commons-compress:1.27.1") // unpacks the .tar.bz2 model downloads

    implementation(platform("androidx.compose:compose-bom:2025.09.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
}
