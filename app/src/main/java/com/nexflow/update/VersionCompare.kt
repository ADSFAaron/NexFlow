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

/**
 * Compares the version a release announces with the one running.
 *
 * What a release calls itself comes from the network, so this is strict on purpose: only
 * `1.9.2` or `v1.9.2` is a version. Anything else — a pre-release suffix, a path, whitespace, a
 * megabyte of digits — is "not a version", and "not a version" is never newer. A malformed or
 * hostile answer therefore ends in "nothing to show", not in a prompt.
 */
object VersionCompare {
    private const val MAX_LENGTH = 32

    // Anchored and bounded, and matched only after the length check above.
    private val FORMAT = Regex("""^v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})$""")

    /** `v1.9.2` → `1.9.2`; null when [text] is not a plain three-part version. */
    fun normalize(text: String): String? = parse(text)?.let { (a, b, c) -> "$a.$b.$c" }

    /** True only when [candidate] and [current] are both versions and [candidate] is higher. */
    fun isNewer(candidate: String, current: String): Boolean {
        val remote = parse(candidate) ?: return false
        val local = parse(current) ?: return false
        return compare(remote, local) > 0
    }

    private fun parse(text: String): Triple<Int, Int, Int>? {
        if (text.length > MAX_LENGTH) return null
        val match = FORMAT.matchEntire(text) ?: return null
        val (a, b, c) = match.destructured
        return Triple(a.toInt(), b.toInt(), c.toInt())
    }

    private fun compare(x: Triple<Int, Int, Int>, y: Triple<Int, Int, Int>): Int =
        compareValuesBy(x, y, { it.first }, { it.second }, { it.third })
}
