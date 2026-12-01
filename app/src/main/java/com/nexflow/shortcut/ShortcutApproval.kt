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
package com.nexflow.shortcut

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Authenticates a shortcut payload created by this installation and binds it to a flow ID. */
internal object ShortcutApproval {
    const val EXTRA_PROOF = "com.nexflow.shortcut.proof"
    private const val PREFS = "shortcut_approval"
    private const val KEY = "key"
    private val lock = Any()

    fun sign(context: Context, id: String): String = signature(id, key(context, create = true)!!)

    fun allows(context: Context, id: String, proof: String?): Boolean {
        if (proof == null || proof.length != 43) return false
        val key = key(context, create = false) ?: return false
        return MessageDigest.isEqual(signature(id, key).toByteArray(Charsets.US_ASCII),
            proof.toByteArray(Charsets.US_ASCII))
    }

    private fun signature(id: String, key: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return Base64.encodeToString(mac.doFinal(id.toByteArray(Charsets.UTF_8)), FLAGS)
    }

    private fun key(context: Context, create: Boolean): ByteArray? = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val prior = prefs.getString(KEY, null)?.let {
            runCatching { Base64.decode(it, FLAGS) }.getOrNull()
        }
        if (prior?.size == 32) return prior
        if (!create) return null
        ByteArray(32).also {
            SecureRandom().nextBytes(it)
            prefs.edit { putString(KEY, Base64.encodeToString(it, FLAGS)) }
        }
    }

    private const val FLAGS = Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE
}
