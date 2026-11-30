// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import android.util.Log

/**
 * What a kept warning (`Log.w`, `Log.e`) may say about a failure (the release review rq-b230564b8af5's NIT-2).
 *
 * An exception's message can hold a picked file's `content://` address, and so its name. So **the release build logs only the exception's class
 * name** after the warning's own fixed text: never the exception, its message or its stack. **The debug and phoneTest builds log the whole
 * exception**, which the operator's diagnosis needs. In the release build R8 renames the app's own exception classes; the build's `mapping.txt`
 * reads them back.
 *
 * [whole] is off until the app turns it on: `FoldmarkApp.onCreate` sets it, in every process (the engine's too), for every build type but release.
 * So a warning written before that, or by code that runs without the app, says less, never more.
 */
object FailureLog {
    /** True: a warning carries the whole exception (debug and phoneTest). False (release, and the default): only its class name. */
    @Volatile var whole: Boolean = false

    /** The warning's text: [what] alone when the whole exception goes with it (or there is none), else [what] and the class name of [e]. */
    fun text(what: String, e: Throwable?): String = if (e == null || whole) what else "$what (${e.javaClass.simpleName})"

    /** The exception to hand to the log: [e] itself when [whole], else none. */
    fun detail(e: Throwable?): Throwable? = if (whole) e else null

    /** For a text that names the failure itself (`"…: $e"`): the exception as text when [whole], else its class name only. */
    fun brief(e: Throwable): String = if (whole) e.toString() else e.javaClass.simpleName

    /** `Log.w` with [text] and [detail]. */
    fun warn(tag: String, what: String, e: Throwable?): Int = Log.w(tag, text(what, e), detail(e))

    /** `Log.e` with [text] and [detail]. */
    fun error(tag: String, what: String, e: Throwable?): Int = Log.e(tag, text(what, e), detail(e))
}
