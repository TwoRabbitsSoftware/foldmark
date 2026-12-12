// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.home.HomeScreen
import com.tworabbitssoftware.foldmark.feature.home.HomeState
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * S-01 Home and SH-11 as the user sees them (04-screens, F-03): the words, the markers, what each entry offers, and the screenshots of the design's three
 * frames (list, first run, unfinished work) in light and dark at 200% text. The rules themselves are tested in `data/store`; here the screen is checked to
 * OFFER only what they allow.
 */
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val zone = ZoneId.systemDefault()
    private val now = ZonedDateTime.of(2026, 11, 13, 22, 30, 0, 0, zone).toInstant().toEpochMilli()
    private fun at(day: Int, hour: Int, minute: Int, month: Int = 11) = ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun entry(n: Int, name: String, opened: Long, source: String? = "Downloads", page: Int = 3, pages: Int = 12, protectedFile: Boolean = false, failed: Boolean = false) =
        RecentEntry(DocumentId("doc-$n"), "content://example/document/$n", name, source, opened, page, pages, openFailed = failed, passwordProtected = protectedFile)

    private val unsaved = HomeItem(entry(1, "Čačak lease agreement.pdf", at(13, 21, 12), page = 3, pages = 12), WorkState.Unsaved)
    private val pending = HomeItem(entry(2, "Šabac insurance claim.pdf", at(13, 18, 40), source = "Drive", page = 1, pages = 6), WorkState.Pending)
    private val locked = HomeItem(entry(3, "Žabalj payslips 2026.pdf", at(12, 9, 5), source = null, page = -1, pages = 0, protectedFile = true), WorkState.Clean)
    private val plain = HomeItem(entry(4, "Ćuprija supplier contract.pdf", at(12, 16, 0), page = 2, pages = 20), WorkState.Clean)
    private val gone = HomeItem(entry(5, "Đurđevdan scan 0412.pdf", at(11, 10, 0)), WorkState.Clean, available = false)
    private val failed = HomeItem(entry(6, "Zabalj tax return 2025.pdf", at(12, 14, 0), source = "Drive", page = -1, pages = 0, failed = true), WorkState.Clean)
    private val old = HomeItem(entry(7, "Building code, full edition.pdf", at(10, 8, 0, month = 11), page = 213, pages = 1240), WorkState.Clean)

    private val everything = listOf(unsaved, pending, locked, plain, gone, old)

    private val opened = ArrayList<String>()
    private val found = ArrayList<String>()
    private val removed = ArrayList<String>()
    private var openFile = 0

    private fun show(
        state: HomeState,
        onShare: ((HomeItem) -> Unit)? = null,
        onOpenSettings: (() -> Unit)? = null,
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FoldmarkTheme(darkTheme = dark) {
                    HomeScreen(
                        state = state,
                        nowMillis = now,
                        thumbnail = { null },
                        onOpenFile = { openFile++ },
                        onOpen = { opened += it.entry.id.value },
                        onFindFile = { found += it.entry.id.value },
                        onRemove = { item, confirmed -> removed += "${item.entry.id.value}:$confirmed" },
                        onOpenSettings = onOpenSettings,
                        onShare = onShare,
                    )
                }
            }
        }
    }

    private fun list(vararg items: HomeItem, remember: Boolean = true) = HomeState(items.toList(), remember, loading = false)
    private fun openSheet(item: HomeItem) {
        compose.onNodeWithTag(HomeTags.more(item.entry.id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- S-01

    @Test fun firstRunShowsTheWelcomeAndOpenFile() {
        show(list())
        compose.onNodeWithTag(HomeTags.EMPTY).assertIsDisplayed()
        compose.onNodeWithText("Open a PDF to start").assertIsDisplayed()
        compose.onNodeWithText("Welcome.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("You can also open a PDF from email or your file manager and choose this app.").assertIsDisplayed()
        compose.onNodeWithText("Recent files").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.OPEN_FILE).performClick()
        assertEquals(1, openFile)
    }

    @Test fun theListShowsNameSourceLastOpenedProgressAndEveryMarker() {
        show(list(*everything.toTypedArray()))
        compose.onNodeWithText("Recent files").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.subtitle(unsaved.entry.id), useUnmergedTree = true).assertTextEquals("Downloads · today, 21:12 · page 4 of 12")
        compose.onNodeWithTag(HomeTags.subtitle(plain.entry.id), useUnmergedTree = true).assertTextEquals("Downloads · yesterday · page 3 of 20")
        compose.onNodeWithTag(HomeTags.subtitle(old.entry.id), useUnmergedTree = true).assertTextEquals("Downloads · 10 Nov · page 214 of 1,240")
        compose.onNodeWithTag(HomeTags.subtitle(locked.entry.id), useUnmergedTree = true).assertTextEquals("Opened from another app · yesterday · protected")
        compose.onNodeWithTag(HomeTags.subtitle(gone.entry.id), useUnmergedTree = true).assertTextEquals("Moved or deleted")
        compose.onNodeWithTag(HomeTags.marker(unsaved.entry.id), useUnmergedTree = true).assertTextEquals("Unsaved changes")
        compose.onNodeWithTag(HomeTags.marker(pending.entry.id), useUnmergedTree = true).assertTextEquals("The last save did not finish")
        compose.onNodeWithTag(HomeTags.marker(locked.entry.id), useUnmergedTree = true).assertTextEquals("Password needed")
        compose.onNodeWithTag(HomeTags.marker(gone.entry.id), useUnmergedTree = true).assertTextEquals("Not available")
        compose.onNodeWithTag(HomeTags.marker(plain.entry.id), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.UNFINISHED_HEADER).assertDoesNotExist()
    }

    @Test fun anOpenThatFailedLastTimeSaysSo() {
        show(list(failed))
        compose.onNodeWithTag(HomeTags.marker(failed.entry.id), useUnmergedTree = true).assertTextEquals("Couldn't open last time")
    }

    @Test fun aPendingSaveWhoseFileIsGoneSaysNotAvailableAndStillOpens() {
        val goneButPending = pending.copy(available = false)
        show(list(goneButPending))
        compose.onNodeWithTag(HomeTags.marker(pending.entry.id), useUnmergedTree = true).assertTextEquals("Not available")
        openSheet(goneButPending)
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertIsDisplayed() // opening it shows D-17's "Not available" form
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE_REASON).assertIsDisplayed()
    }

    @Test fun tappingARowOpensItAndALongPressOpensTheFileActions() {
        show(list(plain, unsaved))
        compose.onNodeWithTag(HomeTags.row(plain.entry.id), useUnmergedTree = true).performClick()
        assertEquals(listOf("doc-4"), opened)
        compose.onNodeWithTag(HomeTags.row(unsaved.entry.id), useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- "Unfinished work" (Remember recent files off)

    @Test fun withRememberRecentFilesOffHomeSaysFoldmarkAndShowsUnfinishedWorkUnderItsHeaderWithTheNote() {
        show(list(unsaved, pending, remember = false))
        compose.onNodeWithText("Foldmark").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.UNFINISHED_HEADER).assertIsDisplayed()
        compose.onNodeWithText("UNFINISHED WORK").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.row(unsaved.entry.id), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.row(pending.entry.id), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Recent files aren't remembered").assertIsDisplayed()
        compose.onNodeWithText("Files with unfinished work stay here until you save or discard it. To see every file you open, turn on Remember recent files.").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.OPEN_SETTINGS).assertDoesNotExist() // Settings has no screen yet: no dead link
    }

    @Test fun theNoteOffersOpenSettingsOnceSettingsCanBeOpened() {
        var settings = 0
        show(list(unsaved, remember = false), onOpenSettings = { settings++ })
        compose.onNodeWithTag(HomeTags.OPEN_SETTINGS).performClick()
        assertEquals(1, settings)
    }

    @Test fun withRememberRecentFilesOffAndNothingUnfinishedHomeIsNotTheFirstRunScreen() {
        show(list(remember = false))
        compose.onNodeWithTag(HomeTags.EMPTY).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.UNFINISHED_CARD).assertIsDisplayed()
    }

    // ---------------------------------------------------------------- SH-11

    @Test fun theFileActionsOfACleanEntryAreOpenAndRemoveFromListAndNeverShare() {
        show(list(plain))
        openSheet(plain)
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed()
        compose.onNodeWithText("The file itself isn't deleted.").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).assertDoesNotExist() // hidden until WO-12 is merged, never a dead item
        compose.onNodeWithTag(HomeTags.SHEET_FIND).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).performClick()
        assertEquals("a clean entry goes without a question", listOf("doc-4:false"), removed)
    }

    @Test fun shareShowsOnlyWhenTheAppProvidesIt() {
        val shared = ArrayList<String>()
        show(list(plain), onShare = { shared += it.entry.id.value })
        openSheet(plain)
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).assertIsDisplayed()
        compose.onNodeWithText("Share the saved file").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).performClick()
        assertEquals(listOf("doc-4"), shared)
    }

    @Test fun aPendingEntryOffersShareTheOldVersionNeverShareTheSavedFileAndAFileThatIsGoneStillOffersIt() {
        // F-73, INV-1: while a save is pending the row sends the backup's copy; it is also offered when the file itself is gone (the backup is still there)
        val shared = ArrayList<String>()
        val goneButPending = pending.copy(available = false)
        show(list(goneButPending), onShare = { shared += it.entry.id.value })
        openSheet(goneButPending)
        compose.onNodeWithText("Share the old version").assertIsDisplayed()
        compose.onNodeWithText("Share the saved file").assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).performClick()
        assertEquals(listOf("doc-2"), shared)
    }

    @Test fun aNotAvailableCleanOrUnsavedEntryOffersNoShareBecauseThereIsNoFileToSend() {
        show(list(gone, unsaved.copy(available = false)), onShare = { })
        openSheet(gone)
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).assertDoesNotExist()
    }

    @Test fun anUnsavedEntryOffersShareTheSavedFile() {
        show(list(unsaved), onShare = { })
        openSheet(unsaved)
        compose.onNodeWithText("Share the saved file").assertIsDisplayed()
        compose.onNodeWithText("Share the old version").assertDoesNotExist()
    }

    @Test fun anUnsavedEntryAsksBeforeItIsRemovedBecauseTheDraftGoesToo() {
        show(list(unsaved))
        openSheet(unsaved)
        compose.onNodeWithText("Your changes are kept safe on this phone. Open the file to save them.").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).performClick()
        compose.waitForIdle()
        assertTrue("nothing is removed before the answer", removed.isEmpty())
        compose.onNodeWithTag("home-confirm").assertIsDisplayed()
        compose.onNodeWithText("Its unsaved changes will be deleted too. The file itself isn't deleted.").assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.CONFIRM_CANCEL).performClick()
        compose.waitForIdle()
        assertTrue("Cancel removes nothing", removed.isEmpty())
        openSheet(unsaved)
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.CONFIRM_REMOVE).performClick()
        assertEquals(listOf("doc-1:true"), removed)
    }

    @Test fun aPendingEntryDoesNotOfferRemoveFromListAndSaysWhy() {
        show(list(pending))
        openSheet(pending)
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE_REASON).assertIsDisplayed()
        compose.onNodeWithText("Finish saving or restore the old version first").assertIsDisplayed()
        assertTrue(removed.isEmpty())
    }

    @Test fun aNotAvailableEntryOffersOnlyFindFileAndRemoveFromList() {
        show(list(gone))
        openSheet(gone)
        compose.onNodeWithTag(HomeTags.SHEET_FIND).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_FIND).performClick()
        assertEquals(listOf("doc-5"), found)
    }

    @Test fun anUnsavedEntryWhoseFileIsGoneOffersFindFileAndNoOpenBecauseFindFileKeepsItsEdits() {
        val goneButUnsaved = unsaved.copy(available = false)
        show(list(goneButUnsaved))
        openSheet(goneButUnsaved)
        compose.onNodeWithTag(HomeTags.SHEET_FIND).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed() // asks first: the edits go with it
    }

    @Test fun aProtectedFileShowsNoPageProgressEvenWhenAPageIsStoredInRowAndSheet() {
        // F-04: whatever page numbers the entry carries (an old list file, a late save of the place), a protected file says "protected", not "page 4 of 12"
        val lockedWithPages = locked.copy(entry = locked.entry.copy(page = 3, pageCount = 12))
        show(list(lockedWithPages))
        compose.onNodeWithTag(HomeTags.subtitle(lockedWithPages.entry.id), useUnmergedTree = true).assertTextEquals("Opened from another app · yesterday · protected")
        compose.onNodeWithText("page 4 of 12", substring = true).assertDoesNotExist()
        openSheet(lockedWithPages)
        compose.onNodeWithText("12 pages", substring = true).assertDoesNotExist()
    }

    @Test fun anEntryPutBackWithoutATimeShowsNoTimeInsteadOfTheYear1970() {
        val noTime = plain.copy(entry = plain.entry.copy(lastOpenedMillis = 0L))
        show(list(noTime))
        compose.onNodeWithTag(HomeTags.subtitle(noTime.entry.id), useUnmergedTree = true).assertTextEquals("Downloads · page 3 of 20")
    }

    /**
     * Review NIT-2 of tk-35fd466e3ad3: in a window that is short AND narrow (a phone's half in split screen, 360 x 380 dp) the top bar's title shares its row with "Open file", Settings and Help, and it
     * stays ONE line, cut with an ellipsis (it wrapped to several lines). Home is drawn at that size and is given a window of that size (`LocalWindowInfo`, which Home asks), so no display change is needed.
     */
    @Test fun inAShortNarrowWindowTheTitleIsOneLineBesideOpenFileSettingsAndHelp() {
        compose.setContent {
            val real = androidx.compose.ui.platform.LocalWindowInfo.current
            val size = with(LocalDensity.current) { androidx.compose.ui.unit.IntSize(360.dp.roundToPx(), 380.dp.roundToPx()) }
            val window = androidx.compose.runtime.remember(real, size) {
                object : androidx.compose.ui.platform.WindowInfo by real {
                    override val containerSize: androidx.compose.ui.unit.IntSize get() = size
                }
            }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalWindowInfo provides window) {
                FoldmarkTheme {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.requiredSize(360.dp, 380.dp)) {
                        HomeScreen(
                            state = list(unsaved, plain),
                            nowMillis = now,
                            thumbnail = { null },
                            onOpenFile = { openFile++ },
                            onOpen = {},
                            onFindFile = {},
                            onRemove = { _, _ -> },
                            onOpenSettings = {},
                            onHelp = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // the short window's bar: "Open file" is in it, beside Settings and Help, on the title's row
        val title = compose.onNodeWithTag(HomeTags.TITLE).fetchSemanticsNode()
        for (tag in listOf(HomeTags.OPEN_FILE, HomeTags.SETTINGS, HomeTags.HELP)) {
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val middle = node.positionInRoot.y + node.size.height / 2f
            assertTrue("$tag is on the title's row (its middle at $middle, the title ${title.positionInRoot.y}..${title.positionInRoot.y + title.size.height})", middle >= title.positionInRoot.y && middle <= title.positionInRoot.y + title.size.height)
        }
        val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
        title.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertEquals("the title \"${layouts.single().layoutInput.text}\" is one line (it is ${title.size.width} px wide)", 1, layouts.single().lineCount)
        // and TalkBack still gets the whole title
        compose.onNodeWithTag(HomeTags.TITLE).assertTextEquals("Recent files")
    }

    // ---------------------------------------------------------------- the screenshots (light and dark, 200% text)

    private fun shot(name: String) {
        val bitmap: Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("evidence"), "home").also { it.mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRoot() = this.onNodeWithTag(HomeTags.SCREEN)

    private fun screenshots(dark: Boolean) {
        val theme = if (dark) "dark" else "light"
        show(list(*everything.toTypedArray()), dark = dark, fontScale = 2f)
        shot("S-01_compact_${theme}_list_text-200")
    }

    @Test fun screenshotListLight() = screenshots(dark = false)

    @Test fun screenshotListDark() = screenshots(dark = true)

    @Test fun screenshotFirstRunLight() {
        show(list(), dark = false, fontScale = 2f)
        shot("S-01_compact_light_first-run_text-200")
    }

    @Test fun screenshotFirstRunDark() {
        show(list(), dark = true, fontScale = 2f)
        shot("S-01_compact_dark_first-run_text-200")
    }

    @Test fun screenshotUnfinishedWorkLight() {
        show(list(unsaved, pending, remember = false), dark = false, fontScale = 2f)
        shot("S-01_compact_light_unfinished-work_text-200")
    }

    @Test fun screenshotUnfinishedWorkDark() {
        show(list(unsaved, pending, remember = false), dark = true, fontScale = 2f)
        shot("S-01_compact_dark_unfinished-work_text-200")
    }
}

