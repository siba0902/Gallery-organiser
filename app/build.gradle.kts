plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.siba.galleryorganiser"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.siba.galleryorganiser"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("boolean", "PHONE_TEST", "${project.hasProperty("emulatorTest")}")
        ndk {
            // Real phones only; the emulator test on GitHub adds x86_64 with -PemulatorTest
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            if (project.hasProperty("emulatorTest")) abiFilters += "x86_64"
        }
    }

    // Same key on every build, so updates install over the old app
    signingConfigs {
        create("family") {
            storeFile = file("family.keystore")
            storePassword = "android"
            keyAlias = "family"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("family")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("family")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        jniLibs { useLegacyPackaging = true } // compresses the vision library: smaller APK
    }
    androidResources { noCompress += "onnx" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.opencv:opencv:4.13.0")
    testImplementation("junit:junit:4.13.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
