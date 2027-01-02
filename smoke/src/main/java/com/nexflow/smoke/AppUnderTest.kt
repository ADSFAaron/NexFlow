/*
 * Copyright 2026 NexFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.nexflow.smoke

import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull

/**
 * The installed app, driven from outside. Everything here clears, stops or taps [packageName] and
 * nothing else: the test may be running on someone's own phone, next to their real NexFlow.
 */
class AppUnderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = connectToDevice()

    /** `com.adsf.nexflow.smoke` on a phone. Only an emulator may be given the published name. */
    val packageName: String = requireNotNull(InstrumentationRegistry.getArguments().getString("targetPackage")) {
        "Pass -e targetPackage <applicationId>; tools/run-smoke.sh does"
    }

    /** Resolves the app's strings in the language the app is shown in. */
    private val strings: Context

    init {
        val emulator = listOf("ro.boot.qemu", "ro.kernel.qemu").any { shell("getprop $it").trim() == "1" }
        check(emulator || packageName.endsWith(".smoke")) { "Refusing to touch $packageName on a real device" }

        // Per-app languages came with Android 13. Before that the app follows the phone, and so do we.
        strings = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val english = Configuration(instrumentation.context.resources.configuration)
            english.setLocale(Locale.US)
            instrumentation.context.createConfigurationContext(english)
        } else {
            instrumentation.context
        }
    }

    fun string(@StringRes id: Int, vararg args: Any): String = strings.getString(id, *args)
    fun plural(@PluralsRes id: Int, count: Int): String = strings.resources.getQuantityString(id, count, count)

    fun text(@StringRes id: Int): BySelector = text(string(id))
    fun text(value: String): BySelector = By.pkg(packageName).text(value)
    fun described(@StringRes id: Int): BySelector = By.pkg(packageName).desc(string(id))
    fun inputs(): BySelector = By.pkg(packageName).clazz("android.widget.EditText")

    /** From a fresh install, through [steps], to an app that never crashed on the way. */
    fun journey(steps: () -> Unit) {
        reset()
        try {
            steps()
        } catch (failure: Throwable) {
            // "Not on screen" is what a crash looks like from here. Say so when that is the reason.
            val exits = failures()
            if (exits.isEmpty()) throw failure
            throw AssertionError("$packageName died: $exits", failure)
        }
        assertEquals(emptyList<String>(), failures())
    }

    /** As after a fresh install. */
    fun reset() {
        shell("pm clear $packageName")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shell("cmd locale set-app-locales $packageName --locales en-US")
        }
    }

    fun launch() {
        shell(
            "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                "-n $packageName/com.nexflow.MainActivity",
        )
    }

    fun forceStop() {
        shell("am force-stop $packageName")
    }

    /**
     * Ends the process the way the system does to get memory back, and says which one it was. Not
     * `force-stop`, which also takes the app's screens away: here the user comes back to them.
     * Only works on a process the system may end, so the engine's foreground service has to be off.
     */
    fun killInBackground(): Int {
        val old = checkNotNull(processId()) { "$packageName is not running" }
        val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000
        while (processId() == old) {
            check(System.nanoTime() < deadline) { "$packageName ($old) cannot be killed: something keeps it in the foreground" }
            shell("am kill $packageName")
            Thread.sleep(POLL_MS)
        }
        report("killed process $old, running after that: ${processId()}")
        return old
    }

    /** Fails unless the app is running again, in another process than [old]. */
    fun assertRestartedSince(old: Int) {
        val now = processId()
        report("process was $old, is $now")
        assertNotNull("$packageName is not running", now)
        assertNotEquals("still the process that should have been killed", old, now)
    }

    private fun processId(): Int? = shell("pidof $packageName").trim().toIntOrNull()

    fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), TIMEOUT_MS)
            ?: throw AssertionError("Not on screen: $selector${interruption()}")

    /** Someone using the phone looks like a broken test. Which app they opened is their business. */
    private fun interruption(): String =
        if (device.currentPackageName == packageName) "" else " ($packageName is not in front)"

    fun findAll(selector: BySelector): List<UiObject2> {
        find(selector)
        return device.findObjects(selector)
    }

    fun isShown(selector: BySelector): Boolean = device.hasObject(selector)

    /** Brings [selector] to where a tap reaches it, on a page that is one long list. */
    fun scrollTo(selector: BySelector) {
        val list = By.pkg(packageName).scrollable(true)
        // A page that fits on the screen has nothing scrollable, and all of it is clear of the bars.
        if (!device.wait(Until.hasObject(list), SHORT_MS)) {
            find(selector)
            return
        }
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            var before: Point? = null
            // Not scrollUntil: it looks once per whole page, and a row can go by between two looks.
            repeat(MAX_SCROLLS) {
                if (isClearOfTheBars(selector, find(list))) return
                // A row a swipe no longer moves is at that end of the list: it never gets to the middle.
                val now = centerNow(selector)
                if (now != null && now == before) return
                before = now
                find(list).keepingOffTheBars().scroll(direction, SCROLL_STEP)
                device.waitForIdle()
            }
        }
        find(selector)
    }

    /**
     * The list runs on underneath the top and bottom bars. A swipe that starts on a bar never reaches it: on a
     * 320x640 screen the default margins start one on each bar, and the list does not move in either direction.
     */
    private fun UiObject2.keepingOffTheBars(): UiObject2 = apply {
        val page = visibleBounds
        setGestureMargins(page.width() / 10, page.height() / 4, page.width() / 10, page.height() / 4)
    }

    /** A row under one of the bars counts as visible although the bar takes its taps. */
    private fun isClearOfTheBars(selector: BySelector, list: UiObject2): Boolean = try {
        val page = list.visibleBounds
        val row = centerNow(selector)
        row != null && row.y > page.top + page.height() / 4 && row.y < page.bottom - page.height() / 4
    } catch (_: StaleObjectException) {
        false
    }

    /** Where [selector] is right now, without waiting for it. */
    private fun centerNow(selector: BySelector): Point? = try {
        device.findObject(selector)?.visibleCenter
    } catch (_: StaleObjectException) {
        null
    }

    /** Whether [selector] leaves the screen shortly; unlike [waitUntilGone], staying is an answer. */
    fun goesAway(selector: BySelector): Boolean = device.wait(Until.gone(selector), SHORT_MS) == true

    fun waitUntilGone(selector: BySelector) {
        if (!device.wait(Until.gone(selector), TIMEOUT_MS)) throw AssertionError("Still on screen: $selector")
    }

    fun tap(selector: BySelector) = device.tapWhenStill(selector, TIMEOUT_MS, ::find)

    /** Where [selector] is, to tap later with [tapAt]. */
    fun center(selector: BySelector): Point = find(selector).visibleCenter

    fun tapAt(point: Point) {
        device.click(point.x, point.y)
    }

    /**
     * Runs [block] with animations slowed down, for a test of what happens while one is still running.
     * [find] and [tap] have no place in it: UI Automator waits for the screen to be still before it
     * looks for anything, so by then the animation is over. The phone's own setting comes back after.
     */
    fun inSlowMotion(block: () -> Unit) {
        val before = shell("settings get global $ANIMATION_SCALE").trim()
        shell("settings put global $ANIMATION_SCALE $SLOW")
        try {
            Thread.sleep(SETTING_ARRIVES_MS)
            block()
        } finally {
            shell(if (before == "null") "settings delete global $ANIMATION_SCALE" else "settings put global $ANIMATION_SCALE $before")
        }
    }

    /** The back gesture where the phone has it, the back key where it does not. */
    fun goBackBySystem() {
        val gestures = shell("settings get secure navigation_mode").trim() == "2"
        report("going back by ${if (gestures) "gesture" else "key"}")
        if (gestures) {
            val y = device.displayHeight / 2
            device.swipe(1, y, device.displayWidth / 2, y, GESTURE_STEPS)
        } else {
            device.pressBack()
        }
    }

    fun pressBackKey() {
        device.pressBack()
    }

    /** Into the report `am instrument` prints. A phone's log is small and may have turned over by then. */
    private fun report(line: String) = instrumentation.sendStatus(IN_PROGRESS, Bundle().apply { putString("nexflow", line) })

    /** Nothing left to draw or announce: what the last tap started has been shown. */
    fun waitForIdle() = device.waitForIdle()

    /** How each earlier process of the app died, when that was a crash or an ANR. */
    fun failures(): List<String> =
        shell("dumpsys activity exit-info $packageName").lines().map(String::trim).filter { line ->
            BAD_EXITS.any { it in line }
        }

    private fun shell(command: String): String = device.executeShellCommand(command)

    private companion object {
        /** A cold start of a shrunk build on a CI emulator without a GPU. */
        const val TIMEOUT_MS = 30_000L
        const val POLL_MS = 250L
        const val SCROLL_STEP = 0.4f
        const val MAX_SCROLLS = 12
        const val GESTURE_STEPS = 20
        const val ANIMATION_SCALE = "animator_duration_scale"
        const val SLOW = 10
        const val SHORT_MS = 1_500L
        const val SETTING_ARRIVES_MS = 500L

        /** Neither a pass (0, which check-instrumentation.sh counts) nor a failure (below 0). */
        const val IN_PROGRESS = 2

        /** ApplicationExitInfo.REASON_CRASH, REASON_CRASH_NATIVE and REASON_ANR, as dumpsys prints them. */
        val BAD_EXITS = listOf("reason=4 ", "reason=5 ", "reason=6 ")
    }
}

/**
 * UI Automator switches every accessibility service on the phone off for as long as it is connected,
 * unless told not to. One of them may be the owner's own NexFlow, which would miss its triggers.
 */
internal fun connectToDevice(): UiDevice {
    Configurator.getInstance().uiAutomationFlags = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
    return UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
}

/** Taps once [selector] has stopped moving, so an opening menu, dialog or result list is not missed. */
internal fun UiDevice.tapWhenStill(selector: BySelector, timeoutMs: Long, find: (BySelector) -> UiObject2) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (true) {
        try {
            val target = find(selector)
            val before = target.visibleBounds
            waitForIdle()
            if (target.visibleBounds == before) {
                target.click()
                return
            }
        } catch (stale: StaleObjectException) {
            if (System.nanoTime() > deadline) throw stale
        }
        if (System.nanoTime() > deadline) throw AssertionError("Never stopped moving: $selector")
    }
}
