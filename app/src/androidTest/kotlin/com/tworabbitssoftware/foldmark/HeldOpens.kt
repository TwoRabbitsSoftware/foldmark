// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import kotlinx.coroutines.CompletableDeferred

/** An engine that holds every open back, so that the window stays on "Opening…" while a test looks at it. [putTheEngineBack] after the documents are closed. */
internal class HeldOpens {
    @Volatile private var gate = CompletableDeferred<Unit>()
    private var original: (() -> PdfEngine)? = null

    /** From now on an open waits for [letThrough]. */
    fun hold() {
        gate = CompletableDeferred()
        if (original != null) return
        val app = app()
        val real = app.engineFactory
        original = real
        app.engineFactory = {
            val engine = real()
            object : PdfEngine by engine {
                override suspend fun open(source: FdProvider, password: String?): OpenResult {
                    gate.await()
                    return engine.open(source, password)
                }

                override suspend fun open(source: FdProvider, password: String?, hint: FormatHint, layout: LayoutSpec?): OpenResult {
                    gate.await()
                    return engine.open(source, password, hint, layout)
                }
            }
        }
        app.resetEngine()
    }

    fun letThrough() {
        gate.complete(Unit)
    }

    fun putTheEngineBack() {
        val real = original ?: return
        original = null
        app().engineFactory = real
        app().resetEngine()
    }
}
