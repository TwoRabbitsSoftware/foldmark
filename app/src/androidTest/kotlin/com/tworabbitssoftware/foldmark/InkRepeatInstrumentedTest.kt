// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.runner.RunWith

/**
 * **`InkInstrumentedTest`, 12 times in one run** (tk-c94fc16d4cd0): a flake that shows once in seven runs is looked for by running the whole class again and again in the same process, in the order it has in a suite,
 * so what one test leaves behind is there for the next, as in a gate (see [RepeatRun]).
 */
@RunWith(RepeatRunner::class)
@RepeatRun(InkInstrumentedTest::class, times = 12)
class InkRepeatInstrumentedTest
