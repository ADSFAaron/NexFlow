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

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.Locale
import org.junit.Assert.assertEquals

/**
 * The installed app, driven from outside. Everything here clears, stops or taps [packageName] and
 * nothing else: the test may be running on someone's own phone, next to their real NexFlow.
 */
class AppUnderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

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
    fun clickable(): BySelector = By.pkg(packageName).clickable(true)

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

    /** Ends the process the way the system does to get memory back. Only works on one it may end. */
    fun killInBackground() {
        val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000
        while (isRunning()) {
            check(System.nanoTime() < deadline) { "$packageName cannot be killed: something keeps it in the foreground" }
            shell("am kill $packageName")
            Thread.sleep(POLL_MS)
        }
    }

    private fun isRunning(): Boolean = shell("pidof $packageName").isNotBlank()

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

    /** Brings [selector] into the middle of a page that is one long list, where a tap reaches it. */
    fun scrollTo(selector: BySelector) {
        val list = By.pkg(packageName).scrollable(true)
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            // Not scrollUntil: it looks once per whole page, and a row can go by between two looks.
            repeat(MAX_SCROLLS) {
                if (isClearOfTheBars(selector, find(list))) return
                find(list).scroll(direction, SCROLL_STEP)
                device.waitForIdle()
            }
        }
        // A row at either end of the list never gets to the middle.
        find(selector)
    }

    /** The list runs on underneath the top bar, and a row there counts as visible although the bar takes its taps. */
    private fun isClearOfTheBars(selector: BySelector, list: UiObject2): Boolean = try {
        val page = list.visibleBounds
        val row = device.findObject(selector)?.visibleCenter
        row != null && row.y > page.top + page.height() / 5 && row.y < page.bottom - page.height() / 10
    } catch (_: StaleObjectException) {
        false
    }

    fun waitUntilGone(selector: BySelector) {
        if (!device.wait(Until.gone(selector), TIMEOUT_MS)) throw AssertionError("Still on screen: $selector")
    }

    fun tap(selector: BySelector) = device.tapWhenStill(selector, TIMEOUT_MS, ::find)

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
        const val MAX_SCROLLS = 8

        /** ApplicationExitInfo.REASON_CRASH, REASON_CRASH_NATIVE and REASON_ANR, as dumpsys prints them. */
        val BAD_EXITS = listOf("reason=4 ", "reason=5 ", "reason=6 ")
    }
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
