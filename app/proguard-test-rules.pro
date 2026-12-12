# SPDX-License-Identifier: AGPL-3.0-or-later
#
# The APP is shrunk with these rules only when the instrumented tests run against the R8-shrunk phoneTest build (-PfoldmarkTestedBuildType=phoneTest). The file is also always the
# phoneTest test APK's testProguardFiles (app/build.gradle.kts), where a rule only keeps things inside that test APK.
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

# The test helpers of src/debug, compiled into the phoneTest build only when the tests are asked to run on it (see app/build.gradle.kts): the tests call them by name and by member
# (the picker host's counters, the stand-in's finishWith, the hang dump's text, the memory bound's sum), and only the test APK refers to HangDumpText and MemoryBound, so R8 would remove or rename them in the app.
# (The keep of everything of ours below holds them as well; these name them, so that narrowing that rule one day does not drop them; tk-db9c87c73d9a.)
# The two stars (**) keep the nested classes too: the tests set PickerHostActivity.requests through its Companion (the second run: NoSuchMethodError on the renamed Companion).
-keep class com.tworabbitssoftware.foldmark.PickerHostActivity** { *; }
-keep class com.tworabbitssoftware.foldmark.PickerEchoActivity** { *; }
-keep class com.tworabbitssoftware.foldmark.StandInContract** { *; }
-keep class com.tworabbitssoftware.foldmark.MotionHostActivity** { *; }
-keep class com.tworabbitssoftware.foldmark.MotionOnActivity** { *; }
-keep class com.tworabbitssoftware.foldmark.MotionRemovedActivity** { *; }
-keep class com.tworabbitssoftware.foldmark.MuPdfWorkerService** { *; }
-keep class com.tworabbitssoftware.foldmark.HangDumpText** { *; }
-keep class com.tworabbitssoftware.foldmark.MemoryBound** { *; }

# The test-only modules (the shared test PDFs, the fake providers): with the tests run on this build they are in the app (phoneTestImplementation) and so left out of the test APK, and only the tests
# use them, so R8 would remove them from the app (the first run: NoClassDefFoundError for Fixtures).
-keep class com.tworabbitssoftware.foldmark.testing.** { *; }

# The classes that the picker and save tests (PickerRequestsInstrumentedTest and the shared scenario Harness, in the test APK) call by name: the recovery screens' controller and picker requests, the save
# and file stores. Kept whole, on this build only, so that R8 neither removes nor renames what the test APK looks up.
-keep class com.tworabbitssoftware.foldmark.feature.recovery.** { *; }
-keep class com.tworabbitssoftware.foldmark.data.save.** { *; }
-keep class com.tworabbitssoftware.foldmark.data.files.** { *; }

# EVERYTHING of ours, and all of AndroidX, on this build only (tk-b4cc88c04f57). The first Test Lab day on the tested build (2026-12-02: 1,025 of 1,073 tests failed before they began) showed why naming
# classes one by one does not work: the tests reach many app internals (LastDocumentStore.clear, ResourceTextWidth, HelpEnvironment, TitleBarKt, ...) and the Compose test library uses Compose classes
# that the app itself never calls (InfiniteAnimationPolicy, SnapshotIntStateKt, TextMeasurer, ...); with the tests on this build those libraries sit in the app, are left out of the test APK, and R8
# removed or renamed what only the tests use. Here R8 still shrinks every other library, and MuPDF's own rules are the ones the phone gets. What the operator's phone and the testers get, the shrunk
# build with OUR classes renamed and removed too, is untouched by this file (the APP is shrunk with it only with -PfoldmarkTestedBuildType=phoneTest; it is also always the phoneTest test APK's testProguardFiles, which only keeps things inside that test APK) and covered by the operator's own use and by the Robo crawls.
# The first emulator check of this (2026-12-02, one pdf-phone start) found the next layer: with Compose kept, every Compose test still failed in createComposeRule on a method of
# androidx.collection that R8 had removed (mutableIntObjectMapOf, NoSuchMethodError), and a static check of the test APK against the app found more of the same in androidx.core, lifecycle,
# arch.core, concurrent.futures and window. So all of AndroidX is kept here, not only Compose.
-keep class androidx.** { *; }
-keep class com.tworabbitssoftware.foldmark.** { *; }
