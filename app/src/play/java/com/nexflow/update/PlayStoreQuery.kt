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

import android.content.Context
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Asks Google Play whether a newer version of this app is published (Play In-App Updates, only
 * its "is there one" half: the user is then sent to the store page, which does the updating).
 *
 * The question goes to the Play Store app on the phone. It fails — and so says nothing — when
 * this copy was not installed from Play, the Play Store app is missing, or the phone is offline.
 */
class PlayStoreQuery(context: Context) {
    private val manager = AppUpdateManagerFactory.create(context.applicationContext)

    suspend fun ask(): StoreAnswer = suspendCancellableCoroutine { continuation ->
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                val answer = if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE) {
                    StoreAnswer.Newer(info.availableVersionCode().toLong())
                } else {
                    StoreAnswer.UpToDate
                }
                if (continuation.isActive) continuation.resume(answer)
            }
            .addOnFailureListener {
                if (continuation.isActive) continuation.resume(StoreAnswer.Failed)
            }
    }
}
