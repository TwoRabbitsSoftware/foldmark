// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.testing.fakeprovider"
}

dependencies {
    implementation(project(":testing:fixtures"))
    // The stand-in engine, the file-backed ledger and the in-memory provider implement these interfaces.
    api(project(":core:model"))
    api(project(":core:session"))
    api(project(":engine:api"))
    api(project(":data:files"))
    implementation(libs.kotlinx.coroutines.core)
}
