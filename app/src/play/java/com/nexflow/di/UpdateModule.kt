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
package com.nexflow.di

import android.content.Context
import com.nexflow.update.PlayStoreQuery
import com.nexflow.update.SharedUpdatePrefs
import com.nexflow.update.StoreQueryUpdateChecker
import com.nexflow.update.UpdateChecker
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * The Play build learns about new versions from Google Play, the only place it may be updated
 * from, and never contacts GitHub. The `github` flavor has its own module.
 */
@Module
@InstallIn(SingletonComponent::class)
object UpdateModule {
    @Provides
    @Singleton
    fun provideUpdateChecker(@ApplicationContext context: Context): UpdateChecker {
        val query = PlayStoreQuery(context)
        return StoreQueryUpdateChecker(
            query = query::ask,
            storeUri = "market://details?id=${context.packageName}",
            storeFallbackUri = "https://play.google.com/store/apps/details?id=${context.packageName}",
            prefs = SharedUpdatePrefs(context),
            clock = System::currentTimeMillis,
        )
    }
}
