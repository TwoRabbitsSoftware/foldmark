// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.engine.mupdf"
    buildFeatures {
        aidl = true
    }
}

dependencies {
    api(project(":engine:api"))
    implementation(project(":core:model"))
    implementation(libs.mupdf.fitz)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
