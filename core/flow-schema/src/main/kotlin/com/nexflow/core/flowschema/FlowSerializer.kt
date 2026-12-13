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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

object FlowSerializer {
    const val CURRENT_SCHEMA_VERSION = 1

    private const val MAX_JSON_BYTES = 2 * 1024 * 1024

    /** Reads through the first excess byte, with no reliance on a provider's reported size. */
    fun readDocument(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_JSON_BYTES + 1 - output.size()))
            if (count == -1) break
            if (count > MAX_JSON_BYTES - output.size()) throw FlowDocumentTooLarge()
            output.write(buffer, 0, count)
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray())).toString()
        } catch (cause: CharacterCodingException) {
            throw InvalidFlowDocumentEncoding(cause)
        }
    }

    fun checkDocumentBounds(json: String) {
        if (json.length > MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) {
            throw FlowDocumentTooLarge()
        }
        requireFlowJsonNesting(json)
    }

    fun decode(input: InputStream): Result<FlowJson> = runCatching {
        decode(readDocument(input)).getOrThrow()
    }

    fun decode(json: String): Result<FlowJson> = decodeForVersion(json, CURRENT_SCHEMA_VERSION)

    /**
     * Decodes a document by the `schema_version` it declares (1 or 2). Whether this build can
     * *store* a v2 flow is the caller's decision; the file itself is the only thing read here.
     */
    fun decodeAnyVersion(json: String): Result<FlowJson> = runCatching {
        checkDocumentBounds(json)
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw IllegalArgumentException("Expected a Flow JSON object")
        val version = root["schema_version"] as? JsonPrimitive
        require(version != null && !version.isString && version.intOrNull != null) {
            "/schema_version: expected an integer"
        }
        val actual = checkNotNull(version.intOrNull)
        if (actual != 1 && actual != 2) throw UnsupportedFlowSchemaVersion(actual, CURRENT_SCHEMA_VERSION)
        decodeFlowObject(root, actual)
    }

    /** Decodes a document under a single explicitly selected format. */
    fun decodeForVersion(json: String, expectedVersion: Int): Result<FlowJson> = runCatching {
        require(expectedVersion == 1 || expectedVersion == 2) { "Unsupported Flow format selection" }
        checkDocumentBounds(json)
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw IllegalArgumentException("Expected a Flow JSON object")
        val version = root["schema_version"] as? JsonPrimitive
        require(version != null && !version.isString && version.intOrNull != null) {
            "/schema_version: expected an integer"
        }
        val actualVersion = checkNotNull(version.intOrNull)
        if (actualVersion != expectedVersion) throw UnsupportedFlowSchemaVersion(actualVersion, expectedVersion)
        decodeFlowObject(root, expectedVersion)
    }

    fun decodeActionPolicy(json: String): ActionPolicy {
        checkDocumentBounds(json)
        val element = Json.parseToJsonElement(json)
        require(element is JsonObject) { "Expected policy to be a JSON object" }
        requireFlowJsonTypes(element, ActionPolicy.serializer().descriptor, "/policy")
        return Json.decodeFromJsonElement<ActionPolicy>(element)
    }

    fun encode(flow: FlowJson): String = Json.encodeToString(FlowJson.serializer(), flow)
}

class UnsupportedFlowSchemaVersion(val actualVersion: Int, expectedVersion: Int) :
    IllegalArgumentException("/schema_version: unsupported version $actualVersion, expected $expectedVersion")

class FlowDocumentTooLarge : IllegalArgumentException("Flow JSON exceeds 2 MiB")

class InvalidFlowDocumentEncoding(cause: CharacterCodingException) :
    IllegalArgumentException("Flow JSON must be UTF-8", cause)

/** Decodes the body after the caller checks the format version. */
internal fun decodeFlowObject(root: JsonObject, version: Int): FlowJson {
    if (version == 1) {
        for (key in listOf("requirements", "execution", "source")) {
            require(key !in root) { "/$key: requires schema 2" }
        }
        (root["actions"] as? JsonArray)?.forEachIndexed { index, value ->
            if (value is JsonObject) {
                for (key in listOf("policy", "origin")) {
                    require(key !in value) { "/actions/$index/$key: requires schema 2" }
                }
            }
        }
    }
    // Flows exported before image templates were removed carry `"assets": []`; that, and only
    // that, is still read. Anything in it is a template this build can no longer match.
    var body = root
    if ("assets" in root) {
        require((root["assets"] as? JsonArray)?.isEmpty() == true) {
            "/assets: image templates are no longer supported"
        }
        body = JsonObject(root - "assets")
    }
    if (version == 2) requireFlowJsonTypes(body, FlowJson.serializer().descriptor)
    else require("assets" !in root) { "/assets: requires schema 2" }
    return Json.decodeFromJsonElement<FlowJson>(body)
}
