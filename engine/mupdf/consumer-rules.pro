# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Rules for R8 in every app that uses this module.
#
# MuPDF's native library (libmupdf_java.so) finds its Java classes, fields and methods by name through JNI, and its AAR ships no rules
# of its own. Without this, R8 would rename or remove them and the engine process would crash on the first page.
-keep class com.artifex.mupdf.fitz.** { *; }
-keep interface com.artifex.mupdf.fitz.** { *; }

# The engine service is started by name from the manifest and the app talks to it through the generated AIDL classes.
-keep class com.tworabbitssoftware.foldmark.engine.mupdf.EngineService { *; }
-keep class com.tworabbitssoftware.foldmark.engine.mupdf.IEngineService { *; }
-keep class com.tworabbitssoftware.foldmark.engine.mupdf.IEngineService$Stub { *; }
-keep class com.tworabbitssoftware.foldmark.engine.mupdf.IEngineService$Stub$Proxy { *; }

# The engine's own native library (libfoldmark_purge.so, tk-ae236818f2aa) finds NativeHeapPurge.purge by its JNI name (class and method): neither may be renamed.
-keepclasseswithmembernames class com.tworabbitssoftware.foldmark.engine.mupdf.NativeHeapPurge {
    native <methods>;
}
