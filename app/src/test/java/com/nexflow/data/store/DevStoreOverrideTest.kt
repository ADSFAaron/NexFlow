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
package com.nexflow.data.store

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DevStoreOverrideTest {
    @TempDir
    lateinit var dir: File

    private val devKey = "-----BEGIN PUBLIC KEY-----\n${StoreKeys.NEXT.lines().filter { !it.startsWith("-----") }.joinToString("")}\n-----END PUBLIC KEY-----\n"

    @Test
    fun `a debug build reads the url and trusts the extra key`() {
        File(dir, "dev_store_url").writeText("https://example.test/store\n")
        File(dir, "dev_store_key.pem").writeText(devKey)

        val config = DevStoreOverride.resolve(dir, debug = true)

        assertEquals("https://example.test/store/", config.baseUrl)
        assertEquals(StoreKeys.trusted.size + 1, config.publicKeys.size)
    }

    @Test
    fun `a release build ignores the files completely`() {
        File(dir, "dev_store_url").writeText("https://example.test/store/")

        assertEquals(FlowStoreConfig.DEFAULT_URL, DevStoreOverride.resolve(dir, debug = false).baseUrl)
    }

    @Test
    fun `no file, or a url that is not http, leaves the real store`() {
        assertEquals(FlowStoreConfig.DEFAULT_URL, DevStoreOverride.resolve(dir, debug = true).baseUrl)
        File(dir, "dev_store_url").writeText("file:///etc/passwd")
        assertEquals(FlowStoreConfig.DEFAULT_URL, DevStoreOverride.resolve(dir, debug = true).baseUrl)
    }

    @Test
    fun `an unreadable extra key is dropped rather than failing startup`() {
        File(dir, "dev_store_url").writeText("https://example.test/")
        File(dir, "dev_store_key.pem").writeText("garbage")

        assertEquals(StoreKeys.trusted.size, DevStoreOverride.resolve(dir, debug = true).publicKeys.size)
    }
}
