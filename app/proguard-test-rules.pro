# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Used only when the instrumented tests run against the R8-shrunk phoneTest build (-PfoldmarkTestedBuildType=phoneTest).
# The tests call these app classes by name, so R8 must leave them. Nothing is added for MuPDF or the engine service: the point of that
# run is to see whether the rules in engine/mupdf/consumer-rules.pro are enough.
-keep class com.tworabbitssoftware.foldmark.FoldmarkApp { *; }
-keep class com.tworabbitssoftware.foldmark.engine.api.** { *; }
-keep class com.tworabbitssoftware.foldmark.core.model.** { *; }

# Annotation classes that only the test libraries mention (the accessibility checks); R8 would stop on them otherwise.
-dontwarn com.google.auto.value.AutoValue
-dontwarn com.google.auto.value.AutoValue$Builder
-dontwarn javax.lang.model.element.Modifier

# The test runner (in the test APK) uses this library through the app's copy; R8 would remove it from the app as unused.
-keep class androidx.tracing.** { *; }

# The test runner and the tests (in the test APK) use Kotlin and coroutines through the app's copy; R8 must not rename them there.
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-keep class com.tworabbitssoftware.foldmark.core.session.** { *; }
-keep class com.tworabbitssoftware.foldmark.feature.viewer.ViewerStates { *; }
-keep class com.tworabbitssoftware.foldmark.feature.viewer.ViewerState { *; }
