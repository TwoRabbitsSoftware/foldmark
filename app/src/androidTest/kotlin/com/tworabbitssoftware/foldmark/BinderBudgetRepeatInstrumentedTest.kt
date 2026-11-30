// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.runner.RunWith

/**
 * **`BinderBudgetInstrumentedTest`, 10 times in one run** (WO-28 follow-up F-1): an outline whose second reply did not always fit the shared binder buffer failed about one time in four, so the class is run again and
 * again in the same process (see [RepeatRun]).
 */
@RunWith(RepeatRunner::class)
@RepeatRun(BinderBudgetInstrumentedTest::class, times = 10)
class BinderBudgetRepeatInstrumentedTest
