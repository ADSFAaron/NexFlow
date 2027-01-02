/*
 * Copyright 2027 NexFlow Contributors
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
package com.nexflow.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import com.nexflow.R

// Not every device has every settings page, or a browser, and starting a screen nothing answers
// throws. Screens outside the app are opened through these, which say so instead of closing the app.

fun Context.startOrExplain(intent: Intent) = openOrExplain { startActivity(intent) }

fun ActivityResultLauncher<Intent>.launchOrExplain(context: Context, intent: Intent) =
    context.openOrExplain { launch(intent) }

private inline fun Context.openOrExplain(open: () -> Unit) {
    try {
        open()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.nothing_can_open, Toast.LENGTH_LONG).show()
    }
}
