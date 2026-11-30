// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.data.store"
}

dependencies {
    api(project(":core:model"))
    api(libs.kotlinx.coroutines.core) // RecentPrefs.version is a StateFlow
    implementation(project(":data:files"))

    testImplementation(libs.junit)
}
