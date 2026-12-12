# SPDX-License-Identifier: AGPL-3.0-or-later
#
# R8 rules of the RELEASE build only (the Play build). The phoneTest build, which is also shrunk, does not use this file: the operator's phone keeps the diagnostic lines it is used for.
#
# The diagnostic lines (FOLDMARK-HANDLE, FOLDMARK-LAYOUT, FOLDMARK-ANNOTATE, WindowClass, ...) are written with Log.i (or Log.d, Log.v): R8 removes those calls from the release build, with the
# text they would write. Log.w and Log.e (a failure that happened) stay. scripts\release\build-release-bundle.ps1 checks that no such tag is left in the bundle.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# The viewer's recomposition counter (a guard test's, debug and phoneTest only): R8 removes every call, and with them the class. build-release-bundle.ps1 checks its tag is not left in the bundle.
-assumenosideeffects class com.tworabbitssoftware.foldmark.feature.viewer.RecompositionProbe {
    public void hit(java.lang.String);
}
