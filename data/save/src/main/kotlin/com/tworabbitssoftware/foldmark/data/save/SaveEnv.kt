// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import android.os.StatFs
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import java.io.File

/** How much room the phone has. A plain interface so the low-storage check can be tested. */
fun interface FreeSpace {
    fun usableBytes(dir: File): Long
}

/** [FreeSpace] over Android's `StatFs`. */
class StatFsFreeSpace : FreeSpace {
    override fun usableBytes(dir: File): Long {
        dir.mkdirs()
        return StatFs(dir.path).availableBytes
    }
}

/** Everything `DocumentSaver` needs from the outside world, so the same code runs against a fake provider and the real resolver. */
class SaveEnv(
    val io: TargetIo,
    val freeSpace: FreeSpace,
    val observer: SaveObserver = SaveObserver.None,
    val clock: () -> Long = System::currentTimeMillis,
    val patience: Patience = Patience(),
    /** Sleeps between read-back polls. Tests may replace it. */
    val pause: (Long) -> Unit = { Thread.sleep(it) },
)
