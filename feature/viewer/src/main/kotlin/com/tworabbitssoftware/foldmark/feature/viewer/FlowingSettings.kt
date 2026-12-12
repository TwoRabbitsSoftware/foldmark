// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.DocumentId

/**
 * **The text size of a flowing file, as the viewer reads and changes it** (F-98, SH-04's Text size row): [percent] is one of `TextSize.STEPS`, one setting for the whole app; [onChange] keeps a new one (the app writes it
 * to its settings, off the main thread). The viewer lays the document out again for it, once the window has settled.
 */
class TextSizeSetting(val percent: Int, val onChange: (Int) -> Unit)

/**
 * F-20 "Page colours" for SH-04's row: what is [chosen] (the stored setting, the same as S-06's), whether this document shows Night as Dim ([picturesAsDim]: a picture file or a comic archive), and what to do on a
 * choice (the app keeps it).
 */
class PageColorsSetting(val chosen: com.tworabbitssoftware.foldmark.core.model.PageColors, val picturesAsDim: Boolean, val onChange: (com.tworabbitssoftware.foldmark.core.model.PageColors) -> Unit)

/** Which Office files already showed their approximate-layout notice (F-98: once for each file); kept by the app (`OfficeNotices`), asked and written off the main thread. */
interface OfficeNoticeMemory {
    suspend fun wasShown(id: DocumentId): Boolean

    suspend fun markShown(id: DocumentId)
}
