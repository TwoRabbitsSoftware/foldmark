// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.core.model.FailureLog
import java.io.File

/**
 * **Asks the C allocator to give the memory it holds free back to the system at once**: `mallopt(M_PURGE)`, through the app's own small native library `libfoldmark_purge.so` (src/main/jni; tk-ae236818f2aa).
 *
 * Why: on a low-memory Android build (a Galaxy A04) the allocator is jemalloc, which hands freed pages back only while the process keeps allocating. After [EngineService] has emptied MuPDF's store the engine
 * is idle, so about 100 MB stayed resident although it was free (tk-25b25158485c). The other phones and the emulators run scudo, which gives large blocks back when they are freed; there the call changes
 * little. It is called **once, right after the store is emptied on purpose**, never after a tile.
 *
 * **An optimisation, never a crash:** if the library does not load, that is logged once and every later call is skipped ([run] returns null).
 */
internal object NativeHeapPurge {
    const val LIBRARY = "foldmark_purge"

    /** `mallopt(M_PURGE, 0)`: 1 when the allocator did it, 0 when it does not know the option. Native: `Java_com_tworabbitssoftware_foldmark_engine_mupdf_NativeHeapPurge_purge` in foldmark_purge.c. */
    @JvmStatic private external fun purge(): Int

    private val call = OptionalNativeCall(LIBRARY, load = { System.loadLibrary(LIBRARY) }, call = { purge() })

    /** The allocator's answer (1 = done), or null when the library is not there. */
    fun run(): Int? = call.run()

    /**
     * The process's resident anonymous memory in KB (`RssAnon` of /proc/self/status: the C heap, the Java heap and the other anonymous memory), or null if it cannot be read. What the purge lowers:
     * `Debug.getNativeHeapAllocatedSize()` does not change with it (the freed memory was already not allocated).
     */
    fun residentAnonymousKb(status: File = File("/proc/self/status")): Long? = try {
        status.useLines { lines -> lines.firstOrNull { it.startsWith("RssAnon:") } }?.removePrefix("RssAnon:")?.trim()?.removeSuffix("kB")?.trim()?.toLongOrNull()
    } catch (_: Exception) {
        null
    }
}

/**
 * A native call that may be missing: [load] runs once, at the first [run]. A library that does not load (or a function that is not in it) is logged once and turns the call off; nothing is thrown.
 */
internal class OptionalNativeCall(private val name: String, private val load: () -> Unit, private val call: () -> Int) {
    private enum class State { NotLoaded, Ready, Off }

    @Volatile private var state = State.NotLoaded

    @Synchronized
    fun run(): Int? {
        if (state == State.NotLoaded) {
            state = try {
                load()
                State.Ready
            } catch (e: LinkageError) { // UnsatisfiedLinkError: the library is not in the APK, or not for this ABI
                FailureLog.warn(TAG, "the native library $name did not load; the allocator purge is skipped", e)
                State.Off
            } catch (e: SecurityException) {
                FailureLog.warn(TAG, "the native library $name may not be loaded; the allocator purge is skipped", e)
                State.Off
            }
        }
        if (state != State.Ready) return null
        return try {
            call()
        } catch (e: LinkageError) { // loaded, but the function is not in it
            FailureLog.warn(TAG, "the native call of $name is missing; the allocator purge is skipped", e)
            state = State.Off
            null
        }
    }

    private companion object {
        const val TAG = "EngineService"
    }
}
