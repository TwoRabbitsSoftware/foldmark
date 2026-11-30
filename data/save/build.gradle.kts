// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.data.save"

    sourceSets {
        // The scenarios are shared with the emulator tests in :app (androidTest): one set of rows, run against two kinds of provider.
        getByName("test").kotlin.directories.add("../../testing/scenarios/kotlin")
    }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:session"))
    api(project(":engine:api"))
    api(project(":data:files"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(project(":testing:fakeprovider"))
}
