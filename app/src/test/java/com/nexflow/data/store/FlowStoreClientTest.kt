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

import com.google.crypto.tink.subtle.Ed25519Sign
import com.nexflow.core.flowschema.StoreIndex
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/**
 * Everything the store client refuses, and what it falls back to. The live store files in
 * test resources prove the app accepts what the store's publish workflow (openssl) produces.
 */
class FlowStoreClientTest {
    @TempDir lateinit var tmp: File

    private val base = "https://store.test/"
    private val key = Ed25519Sign.KeyPair.newKeyPair()
    private val signer = Ed25519Sign(key.privateKey)
    private val requests = mutableListOf<HttpRequestData>()

    private fun resource(name: String) = javaClass.getResourceAsStream("/flowstore/$name")!!.readBytes()

    private fun index(generatedAt: String = "2026-12-03T00:00:00Z", version: Int = StoreIndex.CURRENT_VERSION, flows: String = "[]") =
        """{"index_version":$version,"generated_at":"$generatedAt","flows":$flows}""".toByteArray()

    private fun client(
        keys: List<ByteArray> = listOf(key.publicKey),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = FlowStoreClient(
        HttpClient(MockEngine { requests += it; handler(it) }),
        FlowStoreConfig(base, keys),
        StoreCache(tmp, base),
    )

    /** Serves [indexBytes] signed with [sigBytes], or the test key's signature of it. */
    private fun serving(indexBytes: ByteArray, sigBytes: ByteArray = signer.sign(indexBytes), etag: String? = null):
        suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { request ->
        when (request.url.toString().removePrefix(base)) {
            "index.json" -> respond(indexBytes, headers = etag?.let { headersOf(HttpHeaders.ETag, it) } ?: headersOf())
            "index.json.sig" -> respond(sigBytes)
            else -> respond("", HttpStatusCode.NotFound)
        }
    }

    // ---- signature ----

    @Test
    fun `the live store index verifies against the keys built into the app`() {
        val signature = StoreSignature(StoreKeys.trusted)
        assertTrue(signature.verifies(resource("index.json"), resource("index.json.sig")))
    }

    @Test
    fun `a signed index is accepted and kept for offline use`() = runBlocking {
        val load = client(handler = serving(index())).loadIndex()
        assertNull(load.problem)
        assertEquals("2026-12-03T00:00:00Z", load.index?.generatedAt)

        val offline = client { throw IOException("no network") }.loadIndex()
        assertEquals(StoreProblem.OFFLINE, offline.problem)
        assertEquals("2026-12-03T00:00:00Z", offline.index?.generatedAt)
    }

    @Test
    fun `an index signed by another key is refused and not cached`() = runBlocking {
        val other = Ed25519Sign(Ed25519Sign.KeyPair.newKeyPair().privateKey)
        val bytes = index()
        val load = client(handler = serving(bytes, other.sign(bytes))).loadIndex()
        assertEquals(StoreProblem.BAD_SIGNATURE, load.problem)
        assertNull(load.index)
        assertNull(StoreCache(tmp, base).read())
    }

    @Test
    fun `an index changed after signing is refused, and the last good one is shown`() = runBlocking {
        client(handler = serving(index("2026-12-01T00:00:00Z"))).loadIndex()

        val signed = index("2026-12-03T00:00:00Z")
        val tampered = index("2026-12-03T00:00:00Z", flows = """[]   """)
        val load = client(handler = serving(tampered, signer.sign(signed))).loadIndex()

        assertEquals(StoreProblem.BAD_SIGNATURE, load.problem)
        assertEquals("2026-12-01T00:00:00Z", load.index?.generatedAt)
    }

    @Test
    fun `the reserve key is trusted too`() = runBlocking {
        val next = Ed25519Sign.KeyPair.newKeyPair()
        val bytes = index()
        val load = client(listOf(key.publicKey, next.publicKey), serving(bytes, Ed25519Sign(next.privateKey).sign(bytes)))
            .loadIndex()
        assertNull(load.problem)
    }

    // ---- replay, version ----

    @Test
    fun `an older signed index is refused as a replay`() = runBlocking {
        client(handler = serving(index("2026-12-03T00:00:00Z"))).loadIndex()

        val load = client(handler = serving(index("2026-11-01T00:00:00Z"))).loadIndex()

        assertEquals(StoreProblem.REPLAYED, load.problem)
        assertEquals("2026-12-03T00:00:00Z", load.index?.generatedAt, "the newer copy stays")
    }

    @Test
    fun `the same index again is not a replay`() = runBlocking {
        client(handler = serving(index())).loadIndex()
        assertNull(client(handler = serving(index())).loadIndex().problem)
    }

    @Test
    fun `an index format newer than the app asks for an app update`() = runBlocking {
        val load = client(handler = serving(index(version = StoreIndex.CURRENT_VERSION + 1))).loadIndex()
        assertEquals(StoreProblem.NEEDS_APP_UPDATE, load.problem)
    }

    @Test
    fun `an index of the old format is refused`() = runBlocking {
        val load = client(handler = serving(index(version = 1))).loadIndex()
        assertEquals(StoreProblem.MALFORMED, load.problem)
        assertNull(load.index)
    }

    // ---- caching, size ----

    @Test
    fun `an unchanged index is revalidated with its ETag`() = runBlocking {
        client(handler = serving(index(), etag = "\"v1\"")).loadIndex()
        requests.clear()

        val load = client { respond("", HttpStatusCode.NotModified) }.loadIndex()

        assertEquals("\"v1\"", requests.single().headers[HttpHeaders.IfNoneMatch])
        assertNull(load.problem)
        assertNotNull(load.index)
    }

    @Test
    fun `an index over 1 MB is refused even without a Content-Length`() = runBlocking {
        val huge = ByteArray((FlowStoreClient.MAX_INDEX_BYTES + 1).toInt()) { ' '.code.toByte() }
        val load = client { respond(io.ktor.utils.io.ByteReadChannel(huge)) }.loadIndex()
        assertEquals(StoreProblem.TOO_LARGE, load.problem)
    }

    @Test
    fun `offline with nothing cached shows nothing`() = runBlocking {
        val load = client { throw IOException("no network") }.loadIndex()
        assertEquals(StoreProblem.OFFLINE, load.problem)
        assertNull(load.index)
    }

    // ---- bundles ----

    private fun entry(bundle: String = "bundles/bedtime-quiet-1.json", sha256: String = sha256Hex(resource("bedtime-quiet-1.json"))) =
        StoreIndex.Entry(
            slug = "bedtime-quiet", version = 1, author = "a", languages = emptyMap(), tags = emptyList(),
            minAppVersion = "1.7.1", flavors = listOf("github", "play"), risks = emptyList(), setupCount = 0,
            bundle = bundle, sha256 = sha256,
        )

    private val bundleServer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData =
        { respond(resource("bedtime-quiet-1.json")) }

    @Test
    fun `a live store bundle that matches its checksum is ready to install`() = runBlocking {
        val load = client(handler = bundleServer).loadBundle(entry())
        assertInstanceOf(StoreBundleLoad.Ready::class.java, load)
        assertEquals("bedtime-quiet", (load as StoreBundleLoad.Ready).meta.slug)
    }

    @Test
    fun `a bundle that does not match the signed checksum is refused`() = runBlocking {
        val load = client(handler = bundleServer).loadBundle(entry(sha256 = "0".repeat(64)))
        assertEquals(StoreBundleLoad.Failed(StoreProblem.BAD_CHECKSUM), load)
    }

    @Test
    fun `a bundle path outside the store's layout is never fetched`() = runBlocking {
        val load = client(handler = bundleServer).loadBundle(entry(bundle = "../../evil.json"))
        assertEquals(StoreBundleLoad.Failed(StoreProblem.MALFORMED), load)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a flow in a format this app cannot run is reported, not installed`() = runBlocking {
        val other = resource("bedtime-quiet-1.json").decodeToString()
            .replace("\"schema_version\": 2", "\"schema_version\": 1").toByteArray()
        val load = client { respond(other) }.loadBundle(entry(sha256 = sha256Hex(other)))
        assertEquals(StoreBundleLoad.Unreadable, load)
    }
}
