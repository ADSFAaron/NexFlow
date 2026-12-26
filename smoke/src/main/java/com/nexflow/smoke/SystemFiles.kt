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

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.UUID
import org.junit.Assert.assertTrue

/**
 * The system's own "save as" and "open" screens (DocumentsUI), and the files a test makes with them.
 *
 * The files around ours belong to whoever owns the phone. So every file has a name no one else would
 * use, only a file with exactly that name is ever opened or removed, and nothing here reads or
 * records what else is on the screen. Views are found by resource id: the screen speaks the phone's
 * language, whatever the app's is.
 */
class SystemFiles {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val made = mutableListOf<String>()

    fun newName(): String = "nexflow-smoke-${UUID.randomUUID()}.nexbackup".also { made += it }

    /** On the "save as" screen: saves under [name] where the screen opens, which has to be Downloads. */
    fun save(name: String) {
        typeName(name)
        tap(SAVE)
        assertTrue("Save screen still open", device.wait(Until.gone(SAVE), TIMEOUT_MS))
    }

    private fun typeName(name: String) {
        find(NAME).text = name
        assertTrue(device.wait(Until.hasObject(NAME.text(name)), TIMEOUT_MS))
    }

    fun waitForSaveScreen() {
        find(NAME)
    }

    fun leaveSaveScreen() {
        waitForSaveScreen()
        // The first one may only put the keyboard away.
        repeat(3) {
            if (device.hasObject(SAVE)) device.pressBack()
            if (device.wait(Until.gone(SAVE), SHORT_MS)) return
        }
        throw AssertionError("Save screen still open")
    }

    /** On the "open" screen: searches for [name], because the list may be long, and opens it. */
    fun open(name: String) {
        tap(By.res(SEARCH_BUTTON))
        find(By.res(SEARCH_FIELD)).text = name
        tap(By.res(TITLE).clazz("android.widget.TextView").text(name))
    }

    fun size(name: String): Long? = shell("stat -c %s ${path(name)}").trim().toLongOrNull()

    /** The first [bytes] of [name], as a copy cut short by a failed transfer would have them. */
    fun truncated(name: String, bytes: Int): String = newName().also { copy ->
        shell("dd if=${path(name)} of=${path(copy)} bs=1 count=$bytes")
        check(size(copy) == bytes.toLong()) { "Could not make the truncated copy" }
    }

    /** A file that is not a backup at all. */
    fun unrelated(): String = newName().also { copy ->
        shell("cp /system/etc/hosts ${path(copy)}")
        check((size(copy) ?: 0) > 0) { "Could not make the unrelated file" }
    }

    /** Removes the files made here, wherever they ended up, and nothing else. */
    fun cleanUp() {
        for (name in made) {
            shell("find /sdcard/ -name $name").lines().map(String::trim)
                .filter { it.startsWith("/sdcard/") && it.endsWith("/$name") }
                .forEach { shell("rm $it") }
        }
        made.clear()
    }

    private fun path(name: String) = "/sdcard/Download/$name"

    private fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), TIMEOUT_MS) ?: throw AssertionError(
            "Not on the file screen: $selector" +
                if (device.hasObject(By.pkg(PICKER))) "" else " (the file screen is not in front)",
        )

    private fun tap(selector: BySelector) = device.tapWhenStill(selector, TIMEOUT_MS, ::find)

    private fun shell(command: String): String = device.executeShellCommand(command)

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val SHORT_MS = 3_000L
        const val TITLE = "android:id/title"

        // The package is com.android.documentsui on AOSP and com.google.android.documentsui on most phones.
        val SEARCH_BUTTON = Regex("com\\.(google\\.)?android\\.documentsui:id/option_menu_search").toPattern()
        val SEARCH_FIELD = Regex("com\\.(google\\.)?android\\.documentsui:id/search_src_text").toPattern()
        val PICKER = Regex("com\\.(google\\.)?android\\.documentsui").toPattern()
        val NAME: BySelector get() = By.pkg(PICKER).res(TITLE).clazz("android.widget.EditText")
        val SAVE: BySelector = By.pkg(PICKER).res("android:id/button1")
    }
}
