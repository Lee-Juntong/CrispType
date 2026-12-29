// SPDX-License-Identifier: LicenseRef-MITNC-1.1
// Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3) and global equivalents; see LICENSE.

plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "io.github.leejuntong.crisptype"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.leejuntong.crisptype"
        minSdk = 26
        targetSdk = 34
        versionCode = 200
        versionName = "2.0.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    androidResources {
        noCompress += listOf("bin")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))
}
