// SPDX-License-Identifier: AGPL-3.0-or-later

// The app's own native code: one call that asks the C allocator to give its freed pages back to the system at once (mallopt(M_PURGE)).
// Why: on a low-memory Android build the allocator is jemalloc, which hands freed pages back only while the process keeps allocating;
// the engine is idle once it has emptied MuPDF's store, so about 100 MB stayed resident (tk-25b25158485c, the Galaxy A04). See NativeHeapPurge.kt.

#include <jni.h>
#include <malloc.h>

JNIEXPORT jint JNICALL
Java_com_tworabbitssoftware_foldmark_engine_mupdf_NativeHeapPurge_purge(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    // 1 when the allocator did it, 0 when it does not know the option (bionic has it since API 28; the app's minSdk is 29)
    return mallopt(M_PURGE, 0);
}
