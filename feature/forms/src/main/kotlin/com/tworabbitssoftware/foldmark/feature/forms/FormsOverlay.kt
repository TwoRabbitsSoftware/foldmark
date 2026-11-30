// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageSpace
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The form fields on the pages (F-50, WO-21), a contribution to the viewer's page overlay of the layer [OverlayLayer.Forms]: it draws the frames of the fields (all of them while "Show fields" is on, the
 * active one always) and takes **a tap** on a field, which the controller turns into the filling in. A drag that starts on a field is not its: the page scrolls (a tap-only gesture).
 *
 * [enabled] says whether forms take taps now: not while annotate mode is on (its tools own the touch) and not in a window that has no form.
 */
class FormsOverlay(
    private val controller: FormsController,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
) : PageOverlay {
    override val layer: OverlayLayer = OverlayLayer.Forms

    /** The accent of the theme, set by the screen (the overlay draws outside a composition). */
    @Volatile var accent: Color = Color(0xFF2457C5)

    override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
        val activeId = controller.active
        val all = controller.fieldsShown
        if (!all && activeId == null) return
        val density = scope.density
        for (field in controller.fieldsOf(page)) {
            val isActive = field.id == activeId
            if (!all && !isActive) continue
            for (widget in field.widgets) {
                val r = widget.rect
                val topLeft = space.toPixels(r.left, r.top)
                val size = Size((r.right - r.left) * space.scaleX, (r.bottom - r.top) * space.scaleY)
                if (isActive) scope.drawRect(accent.copy(alpha = 0.14f), topLeft, size)
                scope.drawRect(accent.copy(alpha = if (isActive) 1f else 0.7f), topLeft, size, style = Stroke(width = (if (isActive) 3f else 1.5f) * density))
            }
        }
    }

    override fun touch(touch: PageTouch): PageGesture? {
        if (!enabled()) return null
        // on a field, or anywhere while a field is active (the tap then ends the filling and must not also turn the bars off)
        val onField = FormGeometry.fieldAt(controller.fieldsOf(touch.page), touch.x, touch.y) != null
        if (!onField && controller.active == null) return null
        return object : PageGesture {
            override val takesDrags = false

            override fun ended(page: Int, x: Float, y: Float) {
                scope.launch { controller.tap(page, x, y) }
            }
        }
    }
}
