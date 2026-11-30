// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** SH-06's Copy (04 "Restricted by author", the architect's MIN-10): unavailable BEFORE a tap on a file whose author forbids copying, and for a mark with no text. */
class AnnotationCopyStateTest {
    @Test fun aTextMarkIsCopyableWhenTheAuthorAllowsIt() {
        for (kind in listOf(AnnotationKind.Highlight, AnnotationKind.Underline, AnnotationKind.StrikeOut, AnnotationKind.Squiggly)) {
            assertEquals("$kind", CopyState.Available, annotationCopyState(kind, copyAllowed = true))
        }
    }

    @Test fun aTextMarkOnAFileThatForbidsCopyingIsUnavailableWithTheAuthorsReason() {
        assertEquals(CopyState.Restricted, annotationCopyState(AnnotationKind.Highlight, copyAllowed = false))
    }

    @Test fun anInkMarkAndAnotherAppsMarkHaveNoTextToCopyWhateverTheAuthorAllows() {
        for (kind in listOf(AnnotationKind.Ink, AnnotationKind.Other)) {
            assertEquals("$kind", CopyState.NoText, annotationCopyState(kind, copyAllowed = true))
            assertEquals("$kind", CopyState.NoText, annotationCopyState(kind, copyAllowed = false))
        }
    }

    @Test fun beforeTheEngineHasAnsweredCopyIsCheckingUnavailableWithNoReasonForATextMarkAndNoTextStaysNoText() {
        assertEquals(CopyState.Checking, annotationCopyState(AnnotationKind.Highlight, copyAllowed = null))
        assertEquals("an ink mark has no text whatever the engine says", CopyState.NoText, annotationCopyState(AnnotationKind.Ink, copyAllowed = null))
    }}
