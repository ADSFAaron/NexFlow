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
package com.nexflow.core.flowschema

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepeatedTapTest {
    private val chrome = "com.android.chrome"
    private val next = RecordedNode(resourceId = "NextButton", text = "下一步")
    private val form = listOf("填資料", "姓名", "下一步")
    private val previous = RecordedStep.Tap(chrome, next, form)

    private fun repeat(
        before: RecordedStep? = previous,
        node: RecordedNode = next,
        texts: List<String> = form,
        pkg: String = chrome,
        at: Long = 1_000,
    ) = RepeatedTap.isRepeat(before, previousAt = 0, packageName = pkg, node = node, texts = texts, at = at)

    @Test
    fun `the same button on the same page moments later is the same tap`() {
        assertTrue(repeat(at = 458))
    }

    @Test
    fun `a page that shows the same labels plus a spinner is still the same page`() {
        assertTrue(repeat(texts = form + "處理中"))
        assertTrue(repeat(texts = form.take(2)))
    }

    @Test
    fun `waiting out the window makes it a new tap`() {
        assertTrue(repeat(at = RepeatedTap.WINDOW_MS - 1))
        assertFalse(repeat(at = RepeatedTap.WINDOW_MS))
        assertFalse(repeat(at = 3_000))
    }

    @Test
    fun `the next page of a wizard that shares the button is not a repeat`() {
        assertFalse(repeat(texts = listOf("停車明細", "應繳金額", "下一步")))
    }

    @Test
    fun `another element, another app or another kind of step is not a repeat`() {
        assertFalse(repeat(node = RecordedNode(resourceId = "BackButton", text = "上一步")))
        assertFalse(repeat(pkg = "com.example.other"))
        assertFalse(repeat(before = RecordedStep.LongPress(chrome, next, form)))
        assertFalse(repeat(before = RecordedStep.SetText(chrome, RecordedNode(resourceId = "Name"), "x", form)))
        assertFalse(repeat(before = null))
    }

    @Test
    fun `a clock that went backwards is never a repeat`() {
        assertFalse(RepeatedTap.isRepeat(previous, previousAt = 5_000, chrome, next, form, at = 1_000))
    }
}
