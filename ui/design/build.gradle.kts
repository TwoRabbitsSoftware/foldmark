// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.ui.design"
    buildFeatures {
        compose = true
    }
}

dependencies {
    api(project(":core:model")) // the colour theme and mode choices
    testImplementation(libs.junit)
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.material3)
}
