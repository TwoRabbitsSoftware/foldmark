// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.feature.search"
    buildFeatures {
        compose = true
    }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:session"))
    api(project(":engine:api"))
    // the page overlay (draw on the pages, take touches) and the viewer's state (centre a match): the one way search and the selection reach the pages (technical-approach section 4)
    api(project(":feature:viewer"))
    implementation(project(":ui:design"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
