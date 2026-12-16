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
package com.nexflow.update

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What leaves the phone for GitHub, and what is believed of the answer. */
class GithubReleaseSourceTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun source(
        status: HttpStatusCode = HttpStatusCode.OK,
        body: String = """{"tag_name":"v1.9.1"}""",
        headers: io.ktor.http.Headers = headersOf(HttpHeaders.ETag, "\"abc\""),
    ): GithubReleaseSource {
        val engine = MockEngine { request ->
            requests += request
            respond(ByteReadChannel(body.toByteArray()), status, headers)
        }
        return GithubReleaseSource(HttpClient(engine))
    }

    @Test
    fun `asks the repository's latest release, as a generic client, with nothing else`() = runTest {
        source().latest(etag = null)

        val request = requests.single()
        assertEquals("https://api.github.com/repos/ADSFAaron/NexFlow/releases/latest", request.url.toString())
        assertEquals("NexFlow", request.headers[HttpHeaders.UserAgent])
        assertNull(request.headers[HttpHeaders.IfNoneMatch])
        assertNull(request.headers[HttpHeaders.Authorization])
        assertNull(request.headers[HttpHeaders.Cookie])
    }

    @Test
    fun `reads the tag and the etag`() = runTest {
        val result = source().latest(etag = null)

        assertEquals(ReleaseFetch.Latest("v1.9.1", "\"abc\""), result)
    }

    @Test
    fun `sends the etag back, and a 304 is not modified`() = runTest {
        val result = source(status = HttpStatusCode.NotModified, body = "").latest(etag = "\"abc\"")

        assertEquals("\"abc\"", requests.single().headers[HttpHeaders.IfNoneMatch])
        assertEquals(ReleaseFetch.NotModified, result)
    }

    @Test
    fun `everything else is a failure`() = runTest {
        for (status in listOf(HttpStatusCode.Forbidden, HttpStatusCode.TooManyRequests, HttpStatusCode.NotFound, HttpStatusCode.InternalServerError)) {
            assertEquals(ReleaseFetch.Failed, source(status = status, body = "{}").latest(null), status.toString())
        }
    }

    @Test
    fun `an answer that is not the expected json is a failure`() = runTest {
        for (body in listOf("", "not json", "[]", """{"name":"x"}""", """{"tag_name":5}""")) {
            assertEquals(ReleaseFetch.Failed, source(body = body).latest(null), body)
        }
    }

    /** The page opened is built here from the checked version, so a hostile html_url is never read. */
    @Test
    fun `other fields in the answer are ignored`() = runTest {
        val body = """{"tag_name":"v1.9.1","html_url":"https://evil.test/","body":"<script>","assets":[{"browser_download_url":"https://evil.test/x.apk"}]}"""

        val result = source(body = body).latest(null)

        assertEquals(ReleaseFetch.Latest("v1.9.1", "\"abc\""), result)
    }

    @Test
    fun `an answer over the size limit is a failure`() = runTest {
        val big = """{"tag_name":"v1.9.1","body":"${"x".repeat(GithubReleaseSource.MAX_BODY_BYTES)}"}"""

        assertEquals(ReleaseFetch.Failed, source(body = big).latest(null))
    }

    @Test
    fun `the release page is built from the version, on the project's own repository`() {
        assertEquals(
            "https://github.com/ADSFAaron/NexFlow/releases/tag/v1.9.1",
            GithubReleaseSource.releasePageUrl("1.9.1"),
        )
        assertTrue(GithubReleaseSource.releasePageUrl("1.9.1").startsWith("https://github.com/ADSFAaron/NexFlow/"))
    }

    @Test
    fun `a network error is a failure, not an exception`() = runTest {
        val engine = MockEngine { throw java.io.IOException("offline") }

        assertEquals(ReleaseFetch.Failed, GithubReleaseSource(HttpClient(engine)).latest(null))
    }
}
