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
package com.nexflow.share

import androidx.core.content.IntentCompat
import android.net.Uri
import android.content.Intent
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.trigger.TriggerVariables

/** Longest text taken from a share: it travels to the service in an Intent, which has a size limit. */
const val MAX_SHARED_TEXT = 100_000

private const val MAX_TITLE = 1_000
private const val MAX_URL = 8_192

/** A single character class, so matching cannot backtrack however hostile the text is. */
private val WEB_ADDRESS = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

/** What a share trigger takes. A flow with no choice stored takes text. */
enum class ShareKind {
    TEXT,
    IMAGE,
    ;

    companion object {
        const val CONFIG_KEY = "accept"
        fun of(value: String?): ShareKind = if (value == IMAGE.name) IMAGE else TEXT
    }
}

/**
 * Text or a picture another app sent. Everything in it is chosen by that app.
 *
 * @param image where to read the picture from; it still has to be imported
 *   ([com.nexflow.image.FlowImages.import], which also decides whether it may be read at all).
 */
data class SharedContent(
    val text: String,
    val title: String = "",
    val truncated: Boolean = false,
    val image: Uri? = null,
) {
    companion object {
        /** @return null when [intent] is not a share of text or of one picture, or carries none. */
        fun from(intent: Intent?): SharedContent? {
            if (intent?.action != Intent.ACTION_SEND) return null
            val picture = intent.type?.startsWith("image/") == true
            if (!picture && intent.type?.startsWith("text/") != true) return null
            return try {
                if (picture) {
                    val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    return uri?.let { SharedContent(text = "", image = it) }
                }
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                if (text.isNullOrBlank()) return null
                val title = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE)
                SharedContent(
                    text = text.take(MAX_SHARED_TEXT),
                    title = title?.toString()?.take(MAX_TITLE).orEmpty(),
                    truncated = text.length > MAX_SHARED_TEXT,
                )
            } catch (_: RuntimeException) {
                // Extras that cannot be unparcelled are another app's problem, not a crash of ours.
                null
            }
        }
    }
}

/** The first web address in [text], without the punctuation a sentence puts after it. */
fun firstWebAddress(text: String): String {
    var url = WEB_ADDRESS.find(text)?.value ?: return ""
    url = url.trimEnd('.', ',', ';', ':', '!', '?', '。', '，', '、', '！', '？', '」', '』', '）')
    // "(see https://example.com/a)" — but a Wikipedia address may end in its own parenthesis.
    while (url.endsWith(")") && url.count { it == ')' } > url.count { it == '(' }) url = url.dropLast(1)
    return url.takeIf { it.length <= MAX_URL }.orEmpty()
}

/** The `{{trigger.x}}` values for a run started from a share, using the text as the user left it. */
fun shareVariables(text: String, title: String, image: String = ""): Map<String, String> = mapOf(
    TriggerVariables.TYPE to TriggerType.SHARE.name,
    TriggerVariables.TIMESTAMP to System.currentTimeMillis().toString(),
    TriggerVariables.TEXT to text,
    TriggerVariables.URL to firstWebAddress(text),
    TriggerVariables.TITLE to title,
    TriggerVariables.IMAGE to image,
)
