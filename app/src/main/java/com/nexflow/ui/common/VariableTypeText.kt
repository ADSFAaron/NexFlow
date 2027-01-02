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
package com.nexflow.ui.common

import androidx.annotation.StringRes
import com.nexflow.R
import com.nexflow.core.automation.model.VariableType

/** What a variable of this type is called. */
@get:StringRes
val VariableType.labelRes: Int
    get() = when (this) {
        VariableType.STRING -> R.string.var_type_string
        VariableType.INTEGER -> R.string.var_type_integer
        VariableType.DECIMAL -> R.string.var_type_decimal
        VariableType.BOOLEAN -> R.string.var_type_boolean
    }

/** What to type into a value of this type; null where anything goes. */
@get:StringRes
val VariableType.valueHintRes: Int?
    get() = when (this) {
        VariableType.STRING -> null
        VariableType.INTEGER -> R.string.var_value_integer
        VariableType.DECIMAL -> R.string.var_value_decimal
        VariableType.BOOLEAN -> R.string.var_value_boolean
    }
