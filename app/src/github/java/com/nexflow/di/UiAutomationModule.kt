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
import com.nexflow.core.automation.ui.UiControlExecutor
import com.nexflow.core.automation.ui.UiGestureExecutor
import com.nexflow.core.automation.ui.UiTapExecutor
import com.nexflow.executor.ScreenOrGuardedExecutor
import com.nexflow.executor.SimulateSwipeActionExecutor
import com.nexflow.executor.SimulateTapActionExecutor
import com.nexflow.uiautomation.AndroidUiNodeDriver
import com.nexflow.uiautomation.MlKitUiTextReader
import com.nexflow.uiautomation.ScreenshotRegionReader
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
    fun provideUiTap(driver: AndroidUiNodeDriver, screen: SimulateTapActionExecutor): ActionExecutor =
        ScreenOrGuardedExecutor(screen, UiTapExecutor(driver))

    @Provides @IntoSet
    fun provideUiQuery(driver: AndroidUiNodeDriver, textReader: MlKitUiTextReader): ActionExecutor =
        NodeReadExecutor(ActionType.UI_QUERY, driver, textReader = textReader)

    @Provides @IntoSet
    fun provideUiWait(
        driver: AndroidUiNodeDriver,
        textReader: MlKitUiTextReader,
        regionReader: ScreenshotRegionReader,
    ): ActionExecutor = NodeReadExecutor(
        ActionType.UI_WAIT, driver, textReader = textReader, regionReader = regionReader,
    )

    @Provides @IntoSet
    fun provideUiAssert(
        driver: AndroidUiNodeDriver,
        textReader: MlKitUiTextReader,
        regionReader: ScreenshotRegionReader,
    ): ActionExecutor = NodeReadExecutor(
        ActionType.UI_ASSERT, driver, textReader = textReader, regionReader = regionReader,
    )

    @Provides @IntoSet
    fun provideUiSetText(driver: AndroidUiNodeDriver): ActionExecutor = NodeMutationExecutor(ActionType.UI_SET_TEXT, driver)

    @Provides @IntoSet
    fun provideUiSetChecked(driver: AndroidUiNodeDriver): ActionExecutor = NodeMutationExecutor(ActionType.UI_SET_CHECKED, driver)

    @Provides @IntoSet
    fun provideUiScrollTo(driver: AndroidUiNodeDriver): ActionExecutor = NodeScrollExecutor(driver)

    @Provides @IntoSet
    fun provideUiLongPress(driver: AndroidUiNodeDriver): ActionExecutor = UiGestureExecutor(ActionType.UI_LONG_PRESS, driver)

    @Provides @IntoSet
    fun provideUiGesture(driver: AndroidUiNodeDriver, screen: SimulateSwipeActionExecutor): ActionExecutor =
        ScreenOrGuardedExecutor(screen, UiGestureExecutor(ActionType.UI_GESTURE, driver))

    @Provides @IntoSet
    fun provideUiGlobal(driver: AndroidUiNodeDriver): ActionExecutor = UiControlExecutor(ActionType.UI_GLOBAL_ACTION, driver)

    @Provides @IntoSet
    fun provideUiWaitForUser(driver: AndroidUiNodeDriver): ActionExecutor = UiControlExecutor(ActionType.UI_WAIT_FOR_USER, driver)
}
