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

import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.executor.ScreenSwipeActionExecutor
import com.nexflow.executor.ScreenTapActionExecutor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * The play build runs UI_TAP and UI_GESTURE at screen coordinates only: flows from 1.x (a MacroDroid
 * import with a tap in it) keep working. It has nothing that finds an element, and takes no flow
 * that does.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class UiAutomationModule {
    @Binds @IntoSet
    abstract fun bindScreenTap(impl: ScreenTapActionExecutor): ActionExecutor

    @Binds @IntoSet
    abstract fun bindScreenSwipe(impl: ScreenSwipeActionExecutor): ActionExecutor
}
