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

/** Who installed this copy of the app, as far as the system recorded it. */
object InstallSource {
    /** Obtainium and its F-Droid-built variant. */
    val OBTAINIUM_PACKAGES = setOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")

    /** The installer's package name, or null when unknown (adb, a file manager that left no record). */
    fun installerPackage(context: Context): String? = try {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
    } catch (_: Exception) {
        null
    }

    fun isObtainium(installer: String?): Boolean = installer != null && installer in OBTAINIUM_PACKAGES
}
