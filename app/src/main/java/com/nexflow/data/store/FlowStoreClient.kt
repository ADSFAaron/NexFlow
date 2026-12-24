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

import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException

/** Why the store could not be read, or why what it sent was refused. */
enum class StoreProblem {
    /** No connection, or the request timed out. */
    OFFLINE,

    /** The server answered with an error status. */
    HTTP_ERROR,

    /** The index is newer than this app understands: update the app. */
    NEEDS_APP_UPDATE,

    /** `index.json` is not signed by a trusted store key. */
    BAD_SIGNATURE,

    /** The index is older than one already accepted, so someone is replaying an old copy. */
    REPLAYED,

    /** A file is larger than the store would ever publish. */
    TOO_LARGE,

    /** A flow's file does not match the checksum in the signed index. */
    BAD_CHECKSUM,

    /** A file could not be read as the store's format. */
    MALFORMED,
}

/**
 * The store index to show, and what went wrong getting it. When the network fails, [index] is the
 * last copy that passed every check, with [problem] saying why it may be out of date; it is null
 * only if nothing trustworthy is available at all.
 */
data class StoreIndexLoad(val index: StoreIndex?, val problem: StoreProblem?)

sealed interface StoreBundleLoad {
    data class Ready(val meta: StoreMeta, val flow: FlowJson) : StoreBundleLoad

    /** Authentic, but a flow this app cannot read (a newer format, such as recorded v2 flows). */
    data object Unreadable : StoreBundleLoad

    data class Failed(val problem: StoreProblem) : StoreBundleLoad
}

/** Where the store lives and which keys may sign it. */
data class FlowStoreConfig(val baseUrl: String, val publicKeys: List<ByteArray>) {
    init {
        require(baseUrl.endsWith("/")) { "Base URL must end with /" }
    }

    companion object {
        /**
         * Never rename the repository or the account: this address is compiled into every app.
         * `v2/` is the schema 2 store; the root keeps serving 1.x apps.
         */
        const val DEFAULT_URL = "https://adsfaaron.github.io/nexflow-flow-store/v2/"
    }
}

/**
 * Downloads the Flow Store and refuses anything that does not check out
 * (docs/flow-store/DESIGN.md, P3). The checks, in order:
 *
 * - every response is read up to a size cap, so a hostile or broken server cannot fill memory;
 * - `index.json` must carry a valid Ed25519 signature from a key built into the app;
 * - its `index_version` must be one this app understands;
 * - its `generated_at` must not go backwards, so an old signed index (one listing a flow since
 *   revoked) cannot be served again;
 * - each flow's file must match the sha256 the signed index gives for it.
 *
 * Only an index that passed all of them is cached, and the cache is what is shown offline.
 */
class FlowStoreClient(
    private val http: HttpClient,
    private val config: FlowStoreConfig,
    private val cache: StoreCache,
) {
    private val signature = StoreSignature(config.publicKeys)

    suspend fun loadIndex(): StoreIndexLoad {
        val cached = cache.read()
        val fresh = try {
            fetchIndex(cached)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            Fetched.Problem(StoreProblem.OFFLINE)
        }
        return when (fresh) {
            is Fetched.Accepted -> StoreIndexLoad(fresh.index, null)
            is Fetched.Problem -> StoreIndexLoad(cached?.let(::trustedOrNull), fresh.problem)
        }
    }

    suspend fun loadBundle(entry: StoreIndex.Entry): StoreBundleLoad {
        if (!BUNDLE_PATH.matches(entry.bundle)) return StoreBundleLoad.Failed(StoreProblem.MALFORMED)
        val bytes = try {
            when (val got = get(entry.bundle, MAX_BUNDLE_BYTES)) {
                is Got.Body -> got.bytes
                is Got.Problem -> return StoreBundleLoad.Failed(got.problem)
                Got.NotModified -> return StoreBundleLoad.Failed(StoreProblem.HTTP_ERROR)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            return StoreBundleLoad.Failed(StoreProblem.OFFLINE)
        }
        if (!sha256Hex(bytes).equals(entry.sha256, ignoreCase = true)) {
            return StoreBundleLoad.Failed(StoreProblem.BAD_CHECKSUM)
        }
        val root = runCatching { StoreJson.json.parseToJsonElement(bytes.decodeToString()).jsonObject }
            .getOrElse { return StoreBundleLoad.Failed(StoreProblem.MALFORMED) }
        val meta = runCatching { StoreJson.json.decodeFromJsonElement(StoreMeta.serializer(), root.getValue("meta")) }
            .getOrElse { return StoreBundleLoad.Failed(StoreProblem.MALFORMED) }
        if (meta.slug != entry.slug || meta.version != entry.version) {
            return StoreBundleLoad.Failed(StoreProblem.MALFORMED)
        }
        // The app's own reader, which accepts only the flow format this build runs.
        val flow = root["flow"]?.let { FlowSerializer.decode(it.toString()).getOrNull() }
            ?: return StoreBundleLoad.Unreadable
        return StoreBundleLoad.Ready(meta, flow)
    }

    private sealed interface Fetched {
        data class Accepted(val index: StoreIndex) : Fetched
        data class Problem(val problem: StoreProblem) : Fetched
    }

    private suspend fun fetchIndex(cached: StoreCache.Entry?): Fetched {
        val got = get(INDEX, MAX_INDEX_BYTES, ifNoneMatch = cached?.etag)
        val (indexBytes, etag) = when (got) {
            is Got.Problem -> return Fetched.Problem(got.problem)
            // Re-checked like a download: the cache is a file another process could have changed.
            Got.NotModified -> return cached?.let(::trustedOrNull)?.let(Fetched::Accepted)
                ?: Fetched.Problem(StoreProblem.MALFORMED)
            is Got.Body -> got.bytes to got.etag
        }
        val sig = when (val s = get(SIGNATURE, MAX_SIGNATURE_BYTES)) {
            is Got.Body -> s.bytes
            is Got.Problem -> return Fetched.Problem(s.problem)
            Got.NotModified -> return Fetched.Problem(StoreProblem.HTTP_ERROR)
        }
        val index = when (val checked = check(indexBytes, sig)) {
            is Checked.Ok -> checked.index
            is Checked.Refused -> return Fetched.Problem(checked.problem)
        }
        val floor = cache.floor()
        if (floor != null && isOlder(index.generatedAt, floor)) return Fetched.Problem(StoreProblem.REPLAYED)
        cache.write(StoreCache.Entry(indexBytes, sig, etag), index.generatedAt)
        return Fetched.Accepted(index)
    }

    private fun trustedOrNull(entry: StoreCache.Entry): StoreIndex? =
        (check(entry.index, entry.signature) as? Checked.Ok)?.index

    private sealed interface Checked {
        data class Ok(val index: StoreIndex) : Checked
        data class Refused(val problem: StoreProblem) : Checked
    }

    private fun check(indexBytes: ByteArray, sig: ByteArray): Checked {
        // Signature first: nothing from an unsigned file is parsed, not even its version.
        if (!signature.verifies(indexBytes, sig)) return Checked.Refused(StoreProblem.BAD_SIGNATURE)
        val root = runCatching { StoreJson.json.parseToJsonElement(indexBytes.decodeToString()) as JsonObject }
            .getOrElse { return Checked.Refused(StoreProblem.MALFORMED) }
        val version = root["index_version"]?.jsonPrimitive?.intOrNull
            ?: return Checked.Refused(StoreProblem.MALFORMED)
        if (version > StoreIndex.CURRENT_VERSION) return Checked.Refused(StoreProblem.NEEDS_APP_UPDATE)
        if (version < StoreIndex.CURRENT_VERSION) return Checked.Refused(StoreProblem.MALFORMED)
        val index = runCatching { StoreJson.json.decodeFromJsonElement(StoreIndex.serializer(), root) }
            .getOrElse { return Checked.Refused(StoreProblem.MALFORMED) }
        if (parseInstant(index.generatedAt) == null) return Checked.Refused(StoreProblem.MALFORMED)
        return Checked.Ok(index)
    }

    private sealed interface Got {
        data class Body(val bytes: ByteArray, val etag: String?) : Got
        data object NotModified : Got
        data class Problem(val problem: StoreProblem) : Got
    }

    private suspend fun get(path: String, maxBytes: Long, ifNoneMatch: String? = null): Got =
        http.prepareGet(config.baseUrl + path) {
            if (ifNoneMatch != null) header(HttpHeaders.IfNoneMatch, ifNoneMatch)
        }.execute { response ->
            when {
                response.status == HttpStatusCode.NotModified -> Got.NotModified
                response.status != HttpStatusCode.OK -> Got.Problem(StoreProblem.HTTP_ERROR)
                (response.contentLength() ?: 0) > maxBytes -> Got.Problem(StoreProblem.TOO_LARGE)
                else -> {
                    // Read one byte past the cap: a body without Content-Length can still be too big.
                    val bytes = response.bodyAsChannel().readRemaining(maxBytes + 1).readByteArray()
                    if (bytes.size > maxBytes) Got.Problem(StoreProblem.TOO_LARGE)
                    else Got.Body(bytes, response.headers[HttpHeaders.ETag])
                }
            }
        }

    companion object {
        const val INDEX = "index.json"
        const val SIGNATURE = "index.json.sig"
        const val MAX_INDEX_BYTES = 1L * 1024 * 1024
        const val MAX_BUNDLE_BYTES = 256L * 1024
        const val MAX_SIGNATURE_BYTES = 1024L

        /** What build-index writes; anything else in a signed index is still not fetched. */
        private val BUNDLE_PATH = Regex("""bundles/[a-z0-9-]{3,50}-[0-9]{1,9}\.json""")

        private fun parseInstant(text: String): Instant? =
            try { Instant.parse(text) } catch (_: DateTimeParseException) { null }

        private fun isOlder(candidate: String, floor: String): Boolean {
            val c = parseInstant(candidate) ?: return true
            val f = parseInstant(floor) ?: return false
            return c.isBefore(f)
        }
    }
}
