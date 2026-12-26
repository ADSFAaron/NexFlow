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
package com.nexflow.data

private val WEB_URL = Regex("^https?://", RegexOption.IGNORE_CASE)
private val WHITESPACE = Regex("[\\s\\p{Z}\\p{C}]+")

/**
 * The host [url] leads to, or null when that is not certain and the whole address should be shown
 * instead. [parse] is the parser that will be given the address when the step runs.
 */
internal fun webHost(url: String, parse: (String) -> String?): String? {
    // A backslash is read as a slash by some and not by others: show all of it.
    if (!WEB_URL.containsMatchIn(url) || '\\' in url) return null
    // A variable anywhere before the path can move the host, even one that seems to be a user name.
    if ("{{" in url.substringAfter("://").takeWhile { it !in "/?#" }) return null
    return runCatching { parse(url) }.getOrNull()?.takeIf { it.isNotBlank() }
}

/** Text from a file someone else wrote must not arrange the list it is shown in. */
internal fun String.onOneLine() = replace(WHITESPACE, " ").trim()
