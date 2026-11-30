// SPDX-License-Identifier: AGPL-3.0-or-later

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // MuPDF's own Maven repository (Artifex). Only its group is taken from here.
        maven("https://maven.ghostscript.com/") {
            content { includeGroup("com.artifex.mupdf") }
        }
    }
}

rootProject.name = "foldmark"

// The module layout of docs/plan/mvp-build-plan.md section 4.
include(
    ":app",
    ":core:model",
    ":core:session",
    ":engine:api",
    ":engine:mupdf",
    ":data:files",
    ":data:save",
    ":data:store",
    ":feature:home",
    ":feature:viewer",
    ":feature:search",
    ":feature:tooloptions",
    ":feature:annotate",
    ":feature:ink",
    ":feature:forms",
    ":feature:sign",
    ":feature:recovery",
    ":feature:settings",
    ":ui:design",
    ":testing:fixtures",
    ":testing:fakeprovider",
)
