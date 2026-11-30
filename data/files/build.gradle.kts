// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.data.files"
}

dependencies {
    api(project(":engine:api"))
    api(project(":core:model"))
    testImplementation(libs.junit)
}
