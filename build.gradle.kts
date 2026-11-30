// SPDX-License-Identifier: AGPL-3.0-or-later

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Settings shared by every module (the module layout is in settings.gradle.kts).
subprojects {
    plugins.withId("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = 37
            defaultConfig {
                minSdk = 29
                consumerProguardFiles("consumer-rules.pro")
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests.isReturnDefaultValues = true
            }
            lint {
                abortOnError = true
                warningsAsErrors = true
                // androidx.lifecycle 2.11.0 ships lint checks that AGP 9.5.1's Kotlin cannot load; Lint reports that as an error
                // about the library, not about our code. The two checks it skips are about repeatOnLifecycle and lifecycle.whenX.
                disable += "ObsoleteLintCustomCheck"
                // Dependency, Gradle and compileSdk versions are pinned on purpose (verification metadata, reviewed upgrades); "a newer version is available" is
                // news from the online index, not a fault in our code, and it turned every branch red when the index moved (2026-11-19).
                disable += "GradleDependency"
                disable += "NewerVersionAvailable"
                disable += "AndroidGradlePluginVersion" // the same news for Gradle and the Android Gradle Plugin (2026-11-20: Gradle 9.9.2)
            }
        }
    }
    plugins.withId("com.android.application") {
        extensions.configure<ApplicationExtension> {
            compileSdk = 37
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests.isReturnDefaultValues = true
            }
            lint {
                abortOnError = true
                warningsAsErrors = true
                // androidx.lifecycle 2.11.0 ships lint checks that AGP 9.5.1's Kotlin cannot load; Lint reports that as an error
                // about the library, not about our code. The two checks it skips are about repeatOnLifecycle and lifecycle.whenX.
                disable += "ObsoleteLintCustomCheck"
                // Dependency, Gradle and compileSdk versions are pinned on purpose (verification metadata, reviewed upgrades); "a newer version is available" is
                // news from the online index, not a fault in our code, and it turned every branch red when the index moved (2026-11-19).
                disable += "GradleDependency"
                disable += "NewerVersionAvailable"
                disable += "AndroidGradlePluginVersion" // the same news for Gradle and the Android Gradle Plugin (2026-11-20: Gradle 9.9.2)
                // targetSdk 36 is the decision of technical-approach section 1 (Play requires 36 now; 37 is needed from August 2027).
                disable += "OldTargetApi"
            }
        }
    }
}
