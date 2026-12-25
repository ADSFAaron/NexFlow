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

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackupCodecTest {
    private val document = BackupDocument(
        createdAt = "2026-12-24T00:00:00Z",
        appVersion = "1.9.0",
        secretsIncluded = false,
        flows = listOf(BackupFlow(buildJsonObject { put("name", JsonPrimitive("回家模式")) })),
        globals = listOf(BackupGlobal("count", "INTEGER", "0", "3")),
        files = listOf(BackupFile("wp.img", "AAAA")),
    )
    private val secret = document.copy(secretsIncluded = true)
    private val password = "correct horse".toCharArray()

    @Test
    fun `a file without a password is readable JSON and reads back`() {
        val bytes = BackupCodec.encode(document, null)

        assertFalse(BackupCodec.isEncrypted(bytes))
        assertTrue(bytes.decodeToString().contains("回家模式"))
        assertEquals(document, BackupCodec.decode(bytes, null))
    }

    @Test
    fun `a file with a password shows nothing and needs that password`() {
        val bytes = BackupCodec.encode(secret, password.clone())

        assertTrue(BackupCodec.isEncrypted(bytes))
        assertFalse(bytes.decodeToString().contains("回家模式"))
        assertThrows(BackupPasswordRequired::class.java) { BackupCodec.decode(bytes, null) }
        assertThrows(BackupWrongPassword::class.java) { BackupCodec.decode(bytes, "wrong".toCharArray()) }
        assertEquals(secret, BackupCodec.decode(bytes, password.clone()))
    }

    @Test
    fun `a changed byte anywhere is refused`() {
        val bytes = BackupCodec.encode(secret, password.clone())
        // The salt (header) and the ciphertext are both authenticated.
        for (index in listOf(12, bytes.size - 1)) {
            val damaged = bytes.clone().also { it[index] = (it[index] + 1).toByte() }
            assertThrows(BackupWrongPassword::class.java) { BackupCodec.decode(damaged, password.clone()) }
        }
    }

    @Test
    fun `a file cannot ask for unbounded key derivation`() {
        val bytes = BackupCodec.encode(secret, password.clone())
        // Bytes 5..8 are the iteration count.
        for (i in 5..8) bytes[i] = 0x7F
        assertThrows(BackupUnreadable::class.java) { BackupCodec.decode(bytes, password.clone()) }
    }

    @Test
    fun `secrets are never written without a password`() {
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.encode(secret, null) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.encode(document, password.clone()) }
    }

    @Test
    fun `other files are refused and a newer backup says so`() {
        for (text in listOf("", "hello", "[]", "{}", """{"schema_version":2}""", """{"nexflow_backup":"1"}""")) {
            assertThrows(BackupUnreadable::class.java) { BackupCodec.decode(text.toByteArray(), null) }
        }
        assertThrows(BackupFromNewerApp::class.java) {
            BackupCodec.decode("""{"nexflow_backup":2}""".toByteArray(), null)
        }
        assertThrows(BackupUnreadable::class.java) {
            BackupCodec.decode("[".repeat(100_000).toByteArray(), null)
        }
    }

    @Test
    fun `an oversized stream stops at the limit`() {
        val endless = object : java.io.InputStream() {
            override fun read(): Int = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int = len
        }
        assertThrows(BackupTooLarge::class.java) { BackupCodec.read(endless) }
    }
}
