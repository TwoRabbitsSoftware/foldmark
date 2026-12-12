// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Counts how often a composable of the viewer is composed again, so that a test can fail when the page list is rebuilt on every scroll frame (the fault of tk-e32e85151840: the reading place changes
 * with each frame, and a composable that read it while composing rebuilt the viewer body, the page list and every visible page, about once a frame).
 *
 * **Debug and phoneTest builds only.** The RELEASE build's R8 removes every call of [hit] (`app/proguard-release-rules.pro`), and with them the class; `scripts\release\build-release-bundle.ps1` refuses
 * a bundle that still holds the tag below. A count is a plain integer in a map, never Compose state, so counting cannot cause a recomposition.
 */
class RecompositionProbe {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()

    /** Called at the top of a composable: one more composition of [name]. */
    fun hit(name: String) {
        counts.getOrPut("$TAG $name") { AtomicInteger() }.incrementAndGet()
    }

    /** How many times [name] was composed since the last [clear]. */
    fun count(name: String): Int = counts["$TAG $name"]?.get() ?: 0

    /** Every count, for a test's failure message. */
    fun report(): String = counts.entries.sortedBy { it.key }.joinToString(", ") { "${it.key.removePrefix("$TAG ")}=${it.value.get()}" }

    fun clear() = counts.clear()

    private companion object {
        const val TAG = "FOLDMARK-RECOMPOSE"
    }
}
