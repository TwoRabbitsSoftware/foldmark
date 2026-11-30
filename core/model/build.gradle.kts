// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.core.model"
}

dependencies {
    // StateFlow is part of the contract of ActiveTool and ToolStyles (MIN-2 of the WO-17 interface review)
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
