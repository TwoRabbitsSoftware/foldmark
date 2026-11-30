// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.feature.settings"
    buildFeatures {
        compose = true
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":ui:design"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

// HelpModelTest reads files outside this module (app/font-licences.txt, the licence texts in app's assets, and the font files of every module, to keep the licence screen's font rows and the font files in step, F-87):
// Gradle cannot know them as inputs, so these tests always run instead of being skipped as up to date.
tasks.withType<Test>().configureEach {
    outputs.upToDateWhen { false }
}
