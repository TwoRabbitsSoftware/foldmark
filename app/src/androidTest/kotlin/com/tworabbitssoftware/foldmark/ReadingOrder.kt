// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry

/*
 * TalkBack's reading order of a Compose screen, as the platform gets it. Compose gives the platform that order (`traversalBefore` on each node) only while it counts accessibility as ON, that is while an
 * accessibility service such as TalkBack is enabled; `UiAutomation`, which reads the tree in a test, is not such a service (lesson kn-169d4ad396b3). So a test connects UiAutomation, waits until the
 * platform's accessibility is on in the process, turns on Compose's own switch for tests ([readingOrderAsWithAScreenReaderOn]) and follows the links ([platformReadingOrderFrom]).
 */

/**
 * Connects UiAutomation and waits until the platform's accessibility is on in this process (Compose, once switched on, sends events, and with accessibility off the platform throws), then switches Compose to
 * give its reading order, as with a screen reader on, for [activity]'s Compose view. The switch (`accessibilityForceEnabledForTesting` of the view's accessibility delegate) is Compose's internal one,
 * reached by reflection: re-check it on a Compose upgrade.
 */
internal fun readingOrderAsWithAScreenReaderOn(activity: Activity) {
    fun find(v: View): View? =
        if (v.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") v
        else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
    val view = find(activity.window.decorView) ?: throw AssertionError("no Compose view in the window")
    val delegate = view.javaClass.getMethod("access\$getComposeAccessibilityDelegate\$p", view.javaClass).invoke(null, view)
        ?: throw AssertionError("the Compose view has no accessibility delegate")
    // an internal name ends in its module's mark, which changes between Compose versions ("$ui" in 1.12, "$androidx_compose_ui_ui" in 1.13): the method is found by the start of its name
    fun method(start: String, parameters: Int) = delegate.javaClass.methods.firstOrNull { it.name.startsWith("$start\$") && it.parameterTypes.size == parameters }
        ?: throw AssertionError("Compose's accessibility delegate has no $start (its methods: ${delegate.javaClass.methods.map { it.name }.filter { "Testing" in it || "Semantics" in it }})")
    method("setAccessibilityForceEnabledForTesting", 1).invoke(delegate, true)
    method("onSemanticsChange", 0).invoke(delegate)
}

/** Connects UiAutomation, so that the platform's accessibility is on in this process; true once it is. */
internal fun platformAccessibilityOn(): Boolean {
    InstrumentationRegistry.getInstrumentation().uiAutomation
    return app().getSystemService(AccessibilityManager::class.java).isEnabled
}

/**
 * The reading order of the PLATFORM's accessibility tree of the window in front, from the first node that [isStart] accepts: each node, then the node it is to be read before (`traversalBefore`), and so on.
 * Each node is said as "text=…", "desc=…", "editable desc=…" (an empty edit field has no text) or its class, with its place on the screen. Empty when no node is accepted.
 */
internal fun platformReadingOrderFrom(isStart: (AccessibilityNodeInfo) -> Boolean): List<Pair<String, Rect>> {
    fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (isStart(n)) return n
        for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
        return null
    }
    var node = find(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow) ?: return emptyList()
    val out = ArrayList<Pair<String, Rect>>()
    while (out.size < 100) {
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        val at = Rect().also { node.getBoundsInScreen(it) }
        out += when {
            node.isEditable -> "editable desc=$desc"
            text != null -> "text=$text"
            desc != null -> "desc=$desc"
            else -> "(${node.className})"
        } to at
        node = node.traversalBefore ?: break
    }
    return out
}
