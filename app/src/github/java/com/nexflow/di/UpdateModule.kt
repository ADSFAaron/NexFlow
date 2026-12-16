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
import com.nexflow.update.GithubReleaseSource
import com.nexflow.update.InstallSource
import com.nexflow.update.ReleaseUpdateChecker
import com.nexflow.update.SharedUpdatePrefs
import com.nexflow.update.UpdateChecker
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * The GitHub build learns about new versions from the project's GitHub releases. The `play`
 * flavor has its own module that asks Google Play instead and never contacts GitHub.
 */
@Module
@InstallIn(SingletonComponent::class)
object UpdateModule {
    @Provides
    @Singleton
    fun provideUpdateChecker(
        source: GithubReleaseSource,
        @ApplicationContext context: Context,
    ): UpdateChecker = ReleaseUpdateChecker(
        fetch = source::latest,
        pageUrl = GithubReleaseSource::releasePageUrl,
        prefs = SharedUpdatePrefs(context),
        currentVersion = BuildConfig.VERSION_NAME,
        isManagedExternally = { InstallSource.isObtainium(InstallSource.installerPackage(context)) },
        clock = System::currentTimeMillis,
    )
}
