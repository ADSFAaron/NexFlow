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
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.ui.NodeMutationExecutor
import com.nexflow.core.automation.ui.NodeReadExecutor
import com.nexflow.core.automation.ui.NodeScrollExecutor
import com.nexflow.core.automation.ui.UiGestureExecutor
import com.nexflow.core.automation.ui.UiTapExecutor
import com.nexflow.uiautomation.AndroidUiNodeDriver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
object UiAutomationModule {
    @Provides
    @IntoSet
    fun provideUiTap(driver: AndroidUiNodeDriver): ActionExecutor = UiTapExecutor(driver)

    @Provides @IntoSet
    fun provideUiQuery(driver: AndroidUiNodeDriver): ActionExecutor = NodeReadExecutor(ActionType.UI_QUERY, driver)

    @Provides @IntoSet
    fun provideUiWait(driver: AndroidUiNodeDriver): ActionExecutor = NodeReadExecutor(ActionType.UI_WAIT, driver)

    @Provides @IntoSet
    fun provideUiAssert(driver: AndroidUiNodeDriver): ActionExecutor = NodeReadExecutor(ActionType.UI_ASSERT, driver)

    @Provides @IntoSet
    fun provideUiSetText(driver: AndroidUiNodeDriver): ActionExecutor = NodeMutationExecutor(ActionType.UI_SET_TEXT, driver)

    @Provides @IntoSet
    fun provideUiSetChecked(driver: AndroidUiNodeDriver): ActionExecutor = NodeMutationExecutor(ActionType.UI_SET_CHECKED, driver)

    @Provides @IntoSet
    fun provideUiScrollTo(driver: AndroidUiNodeDriver): ActionExecutor = NodeScrollExecutor(driver)

    @Provides @IntoSet
    fun provideUiLongPress(driver: AndroidUiNodeDriver): ActionExecutor = UiGestureExecutor(ActionType.UI_LONG_PRESS, driver)

    @Provides @IntoSet
    fun provideUiGesture(driver: AndroidUiNodeDriver): ActionExecutor = UiGestureExecutor(ActionType.UI_GESTURE, driver)
}
