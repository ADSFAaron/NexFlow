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

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * A full backup (`.nexbackup`): every flow, the global variables, the store's install records
 * and the wallpapers flows use (docs/plans/BACKUP.md).
 *
 * Each flow is kept as the object a `.flow` file would hold, so it is read by the same decoder as
 * an import, and one that cannot be read does not take the others with it.
 */
@Serializable
data class BackupDocument(
    @SerialName("nexflow_backup") val format: Int = BackupCodec.FORMAT,
    @SerialName("created_at") val createdAt: String,
    @SerialName("app_version") val appVersion: String,
    /**
     * False when the file was made without a password: header values, tokens, secret-named
     * variables and ask-on-run answers are blank.
     */
    @SerialName("secrets_included") val secretsIncluded: Boolean,
    val flows: List<BackupFlow> = emptyList(),
    @SerialName("global_variables") val globals: List<BackupGlobal> = emptyList(),
    val files: List<BackupFile> = emptyList(),
)

@Serializable
data class BackupFlow(
    val flow: JsonObject,
    @SerialName("store_install") val storeInstall: BackupStoreInstall? = null,
)

/** The record that lets a flow installed from the store keep receiving updates. */
@Serializable
data class BackupStoreInstall(
    val slug: String,
    @SerialName("install_seq") val installSeq: Int,
    val version: Int,
    @SerialName("setup_values") val setupValues: String,
    @SerialName("secret_ids") val secretIds: String,
    @SerialName("content_fingerprint") val contentFingerprint: String,
    @SerialName("setup_targets") val setupTargets: String? = null,
    @SerialName("installed_at") val installedAt: Long = 0,
    /** A flow the store withdrew keeps saying so after a restore. */
    @SerialName("revoked_handled") val revokedHandled: Boolean = false,
    @SerialName("revoked_reason") val revokedReason: String? = null,
)

@Serializable
data class BackupGlobal(
    val name: String,
    val type: String,
    @SerialName("default_value") val defaultValue: String,
    @SerialName("current_value") val currentValue: String? = null,
)

/** [data] is base64. */
@Serializable
data class BackupFile(val name: String, val data: String)

/**
 * What the user made of a flow, without when it was made or whether it is on: two flows with the
 * same content are the same flow as far as a restore is concerned.
 */
fun FlowJson.backupContent(): FlowJson = copy(
    enabled = false,
    createdAt = "",
    updatedAt = "",
    requirements = null,
    globalVariables = emptyList(),
)

class BackupPasswordRequired : IllegalArgumentException("The backup is encrypted")

/** A wrong password and a damaged file look the same: the authentication tag does not match. */
class BackupWrongPassword : IllegalArgumentException("Wrong password, or the file is damaged")

class BackupUnreadable(cause: Throwable? = null) : IllegalArgumentException("Not a NexFlow backup", cause)

class BackupFromNewerApp : IllegalArgumentException("Made by a newer version of NexFlow")

class BackupTooLarge : IllegalArgumentException("Backup exceeds ${BackupCodec.MAX_BYTES / (1024 * 1024)} MiB")

/**
 * Reads and writes backup files. Without a password the file is the JSON itself; with one it is
 * `NXBK`, a version byte, the PBKDF2 iteration count, salt and IV, then the JSON under
 * AES-256-GCM with that header authenticated.
 */
object BackupCodec {
    const val FORMAT = 1
    const val MAX_BYTES = 48 * 1024 * 1024

    private val MAGIC = "NXBK".toByteArray(Charsets.US_ASCII)
    private const val CRYPTO_VERSION: Byte = 1
    private const val ITERATIONS = 600_000

    /** A file must not be able to ask for minutes of key derivation, or for next to none. */
    private val ACCEPTED_ITERATIONS = 100_000..2_000_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + IV_BYTES

    /** A flow sits three levels down: document, flows, entry. */
    private const val MAX_DEPTH = 70

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    fun isEncrypted(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC.size && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    fun read(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            if (count > MAX_BYTES - output.size()) throw BackupTooLarge()
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    fun encode(document: BackupDocument, password: CharArray?, random: SecureRandom = SecureRandom()): ByteArray {
        require(document.secretsIncluded == (password != null)) { "Secrets are written only under a password" }
        val plain = json.encodeToString(BackupDocument.serializer(), document).toByteArray(Charsets.UTF_8)
        // Checked before writing: a backup that cannot be read back is worse than none.
        if (plain.size > MAX_BYTES - HEADER_BYTES - TAG_BITS / 8) throw BackupTooLarge()
        if (password == null) return plain

        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(CRYPTO_VERSION).putInt(ITERATIONS).put(salt).put(iv).array()
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, ITERATIONS, iv)
        cipher.updateAAD(header)
        return header + cipher.doFinal(plain)
    }

    fun decode(bytes: ByteArray, password: CharArray?): BackupDocument {
        if (bytes.size > MAX_BYTES) throw BackupTooLarge()
        val plain = if (isEncrypted(bytes)) decrypt(bytes, password ?: throw BackupPasswordRequired()) else bytes
        val document = try {
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plain)).toString()
            requireFlowJsonNesting(text, MAX_DEPTH)
            val root = Json.parseToJsonElement(text) as? JsonObject ?: throw BackupUnreadable()
            val format = (root["nexflow_backup"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: throw BackupUnreadable()
            if (format > FORMAT) throw BackupFromNewerApp()
            json.decodeFromJsonElement(BackupDocument.serializer(), root)
        } catch (e: BackupUnreadable) {
            throw e
        } catch (e: BackupFromNewerApp) {
            throw e
        } catch (e: CharacterCodingException) {
            throw BackupUnreadable(e)
        } catch (e: IllegalArgumentException) {
            throw BackupUnreadable(e)
        }
        return document
    }

    private fun decrypt(bytes: ByteArray, password: CharArray): ByteArray {
        if (bytes.size < HEADER_BYTES + TAG_BITS / 8) throw BackupUnreadable()
        val header = ByteBuffer.wrap(bytes, 0, HEADER_BYTES)
        header.position(MAGIC.size)
        val version = header.get()
        if (version > CRYPTO_VERSION) throw BackupFromNewerApp()
        val iterations = header.getInt()
        if (version != CRYPTO_VERSION || iterations !in ACCEPTED_ITERATIONS) throw BackupUnreadable()
        val salt = ByteArray(SALT_BYTES).also { header.get(it) }
        val iv = ByteArray(IV_BYTES).also { header.get(it) }
        return try {
            val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, iterations, iv)
            cipher.updateAAD(bytes, 0, HEADER_BYTES)
            cipher.doFinal(bytes, HEADER_BYTES, bytes.size - HEADER_BYTES)
        } catch (_: GeneralSecurityException) {
            throw BackupWrongPassword()
        }
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, iterations: Int, iv: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        }
    }
}
