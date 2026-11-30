// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.runner.Description
import org.junit.runner.Runner
import org.junit.runner.manipulation.Filter
import org.junit.runner.notification.RunNotifier
import kotlin.reflect.KClass

/**
 * **Run a test class (or some of its tests) again and again in one process**: how a flake that shows one time in seven is looked for. A class that is to be repeated is an empty class with
 * `@RunWith(RepeatRunner::class)` and this annotation, which names the test class, how many rounds, and (optionally) the names of the only tests to run:
 *
 * ```
 * @RunWith(RepeatRunner::class)
 * @RepeatRun(InkInstrumentedTest::class, times = 12)
 * class InkRepeatInstrumentedTest
 * ```
 *
 * Not part of the ordinary suites: **it does nothing (no test, no description) unless the run's `class` argument (`-Tests`) names the repeat class**, so a whole suite is not many times longer. A failure is the failure of the
 * test that failed, with its own message; the log tells the round (`FOLDMARK-REPEAT`). The whole class runs in its own order each round, so what one test leaves behind is there for the next, as in a gate.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class RepeatRun(val test: KClass<*>, val times: Int = 10, val only: Array<String> = [])

/** The one runner of every repeat class (see [RepeatRun]); the class it is put on gives its own name to the `class` argument and the log. */
class RepeatRunner(repeatClass: Class<*>) : Runner() {
    private val spec = checkNotNull(repeatClass.getAnnotation(RepeatRun::class.java)) { "${repeatClass.simpleName} has no @RepeatRun" }
    private val name = repeatClass.simpleName
    private val wanted: Boolean = InstrumentationRegistry.getArguments().getString("class").orEmpty().contains(name)

    // built only when asked for: a class that is not asked for must not even load the test it repeats
    private val delegate: AndroidJUnit4? = if (!wanted) null else AndroidJUnit4(spec.test.java).also { runner ->
        if (spec.only.isNotEmpty()) runner.filter(object : Filter() {
            override fun shouldRun(description: Description) = description.methodName == null || description.methodName in spec.only
            override fun describe() = "only ${spec.only.joinToString()}"
        })
    }

    override fun getDescription(): Description = delegate?.description ?: Description.createSuiteDescription("$name (not asked for)")

    override fun run(notifier: RunNotifier) {
        val runner = delegate ?: return
        for (round in 1..spec.times) {
            android.util.Log.i("FOLDMARK-REPEAT", "$name: round $round of ${spec.times}")
            runner.run(notifier)
        }
    }
}
