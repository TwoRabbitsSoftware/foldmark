// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.tworabbitssoftware.foldmark.engine.mupdf"
    buildFeatures {
        aidl = true
    }
    // The app's own native code: one small library (src/main/jni, libfoldmark_purge.so) that asks the allocator to give freed memory back (NativeHeapPurge, tk-ae236818f2aa).
    // Built with ndk-build from the NDK in the team's SDK (no CMake); the version is pinned, and only the two 64-bit ABIs are built, as for MuPDF.
    ndkVersion = "29.0.14206865"
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }
    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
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
