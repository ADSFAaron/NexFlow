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

import java.io.File

/**
 * Lets a debug build read a test store instead of the real one, so the store can be tried end to
 * end (a draft index, a revoked flow, a bad signature) without publishing anything.
 *
 * Two optional files in the app's private `files/` directory, written with `adb shell run-as`:
 * - `dev_store_url`: the store's base URL;
 * - `dev_store_key.pem`: the public key that test store signs with, trusted in addition to the real ones.
 *
 * A release build never looks: [resolve] returns the real config when `debug` is false, so there is
 * no switch in a shipped app that could point it at another store.
 */
object DevStoreOverride {
    fun resolve(filesDir: File, debug: Boolean): FlowStoreConfig {
        val real = FlowStoreConfig(FlowStoreConfig.DEFAULT_URL, StoreKeys.trusted)
        if (!debug) return real
        val url = File(filesDir, "dev_store_url").takeIf { it.isFile }?.readText()?.trim().orEmpty()
        if (!url.startsWith("https://") && !url.startsWith("http://")) return real
        val devKey = runCatching {
            File(filesDir, "dev_store_key.pem").takeIf { it.isFile }?.readText()?.let(StoreSignature::rawKeyFromPem)
        }.getOrNull()
        return FlowStoreConfig(
            baseUrl = if (url.endsWith("/")) url else "$url/",
            publicKeys = real.publicKeys + listOfNotNull(devKey),
        )
    }
}
