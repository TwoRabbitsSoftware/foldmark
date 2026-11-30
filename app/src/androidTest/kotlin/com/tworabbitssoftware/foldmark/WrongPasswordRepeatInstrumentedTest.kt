// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.runner.RunWith

/**
 * **`OpeningInstrumentedTest.aWrongPasswordClearsTheFieldAndKeepsTheFocusInIt`, 10 times in one run** (tk-014b0ab7b12f): a failure that shows on the open fold sometimes is looked for by running that one test again and
 * again in the same process (see [RepeatRun]).
 */
@RunWith(RepeatRunner::class)
@RepeatRun(OpeningInstrumentedTest::class, times = 10, only = ["aWrongPasswordClearsTheFieldAndKeepsTheFocusInIt"])
class WrongPasswordRepeatInstrumentedTest
