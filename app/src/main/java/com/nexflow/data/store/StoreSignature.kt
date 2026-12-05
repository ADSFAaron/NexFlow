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

import com.google.crypto.tink.subtle.Ed25519Verify
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * Checks the store's `index.json.sig`: a raw 64-byte Ed25519 signature over the exact bytes of
 * `index.json`, as `openssl pkeyutl -sign -rawin` writes it in the store's publish workflow.
 *
 * Any one of the trusted keys is enough, so the store can switch from `current` to `next`
 * (SECURITY.md in the store repo) without breaking apps that already trust both.
 */
class StoreSignature(publicKeys: List<ByteArray>) {
    private val verifiers = publicKeys.map { Ed25519Verify(it) }

    init {
        require(verifiers.isNotEmpty()) { "No store keys" }
    }

    fun verifies(data: ByteArray, signature: ByteArray): Boolean = verifiers.any {
        try {
            it.verify(signature, data)
            true
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    companion object {
        /** DER prefix of an Ed25519 SubjectPublicKeyInfo; the 32-byte key follows it. */
        private val SPKI_PREFIX = byteArrayOf(
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
        )

        /** The raw key from a PEM `PUBLIC KEY`, as `openssl pkey -pubout` writes it (the store's `keys/current.pub`). */
        fun rawKeyFromPem(pem: String): ByteArray {
            val body = pem.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("-----") }
                .joinToString("")
            val der = Base64.getDecoder().decode(body)
            require(der.size == SPKI_PREFIX.size + 32 && der.copyOfRange(0, SPKI_PREFIX.size).contentEquals(SPKI_PREFIX)) {
                "Not an Ed25519 public key"
            }
            return der.copyOfRange(SPKI_PREFIX.size, der.size)
        }
    }
}

/**
 * The store's public keys, copied from `keys/current.pub` and `keys/next.pub` in
 * ADSFAaron/nexflow-flow-store. Changing them is an app release: see that repo's SECURITY.md.
 */
object StoreKeys {
    const val CURRENT = """-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAJ61/RXmBPGQ8bnAhfb3l2Eu3twraDKy+jgtLS5WQZbY=
-----END PUBLIC KEY-----"""

    const val NEXT = """-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEAg8GsYnyLm4FG6xgly1mz31T9OkgZlnU1Plk8dPYZeCY=
-----END PUBLIC KEY-----"""

    val trusted: List<ByteArray> get() = listOf(CURRENT, NEXT).map(StoreSignature::rawKeyFromPem)
}
