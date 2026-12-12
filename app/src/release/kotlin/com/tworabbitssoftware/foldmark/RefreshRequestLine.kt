// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity

/**
 * The store build has no refresh-request line (NFR-14). The line and its words are in src/diagnostic, which only the debug and phoneTest builds compile, and there it shows only when an instrumented test asks.
 */
@Suppress("UNUSED_PARAMETER")
internal fun showRefreshRequestLine(activity: Activity, controller: RefreshRateController) = Unit
