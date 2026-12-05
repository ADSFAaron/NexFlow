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
import com.nexflow.BuildConfig
import com.nexflow.data.store.DevStoreOverride
import com.nexflow.data.store.FlowStoreClient
import com.nexflow.data.store.FlowStoreConfig
import com.nexflow.data.store.StoreCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object StoreModule {
    @Provides
    @Singleton
    fun provideFlowStoreConfig(@ApplicationContext context: Context): FlowStoreConfig =
        DevStoreOverride.resolve(context.filesDir, BuildConfig.DEBUG)

    @Provides
    @Singleton
    fun provideFlowStoreClient(
        http: HttpClient,
        config: FlowStoreConfig,
        @ApplicationContext context: Context,
    ): FlowStoreClient = FlowStoreClient(http, config, StoreCache(File(context.filesDir, "flow_store"), config.baseUrl))
}
