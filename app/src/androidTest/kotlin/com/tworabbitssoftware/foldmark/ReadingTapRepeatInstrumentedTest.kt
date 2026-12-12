// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.runner.RunWith

/**
 * **The reading-mode tap test and the aim tests, 10 times in one run** (tk-436aa8663cef): the reading-mode tap test (since F-43's cycle marks-in-reading `AnnotateModeInstrumentedTest.inReadingModeATapOnAMarkSelectsItAndALongPressOffersChangeMark`:
 * a repeated tap on a mark now selects it) aimed at a point of the page that the page was not at on the open fold; these tests are run again and again in the same process (see [RepeatRun]).
 */
@RunWith(RepeatRunner::class)
@RepeatRun(
    AnnotateModeInstrumentedTest::class, times = 10,
    only = [
        "inReadingModeATapOnAMarkSelectsItAndALongPressOffersChangeMark",
        "aTapAimedAtAPointOfThePageIsInjectedWhereThePageHasThatPoint",
        "aTapAimedAtAWordIsSeenByTheAppAtThatWordOnThePlainPage",
        "aTapAimedAtAWordIsSeenByTheAppAtThatWordInAnnotateMode",
        "aTapAimedAtAWordIsSeenByTheAppAtThatWordWhileContentsOpensAndClosesBesideThePages",
        "aTapAimedAtAWordIsSeenByTheAppAtThatWordInReadingModeAfterDone",
    ],
)
class ReadingTapRepeatInstrumentedTest
