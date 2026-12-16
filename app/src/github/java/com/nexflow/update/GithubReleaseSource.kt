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
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

/**
 * Reads the newest release of the project's repository from GitHub's public API: one
 * unauthenticated GET, which carries nothing but the caller's address and the fixed client name
 * `NexFlow`. `/releases/latest` already leaves out drafts and pre-releases.
 *
 * The answer is untrusted input. Only `tag_name` is read, and the caller accepts it only if it is
 * a plain version; the `html_url` GitHub also sends is deliberately ignored, because the page the
 * user is sent to is built from the validated version ([releasePageUrl]).
 */
class GithubReleaseSource @Inject constructor(
    private val client: HttpClient,
) {
    suspend fun latest(etag: String?): ReleaseFetch = try {
        client.prepareRequest(LATEST_URL) {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            // A generic client name: no version, nothing that tells one phone from another.
            header(HttpHeaders.UserAgent, "NexFlow")
            if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
        }.execute { response ->
            when (response.status) {
                HttpStatusCode.NotModified -> ReleaseFetch.NotModified
                HttpStatusCode.OK -> {
                    val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1L).readByteArray()
                    if (bytes.size > MAX_BODY_BYTES) {
                        ReleaseFetch.Failed
                    } else {
                        val release = json.decodeFromString<Release>(bytes.decodeToString())
                        ReleaseFetch.Latest(release.tagName, response.headers[HttpHeaders.ETag])
                    }
                }
                // Rate-limited (403/429), repository gone, GitHub down: all just "not now".
                else -> ReleaseFetch.Failed
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ReleaseFetch.Failed
    }

    @Serializable
    private class Release(@SerialName("tag_name") val tagName: String)

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/ADSFAaron/NexFlow/releases/latest"

        /** The release list can carry long notes and many assets; a tag is all that is wanted. */
        const val MAX_BODY_BYTES = 1024 * 1024

        private val json = Json { ignoreUnknownKeys = true }

        /** The page of release [version] (`1.9.2`); the tag convention is `v` + version. */
        fun releasePageUrl(version: String): String = "https://github.com/ADSFAaron/NexFlow/releases/tag/v$version"
    }
}
