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
package com.nexflow.core.flowschema

/** The locators a run tries, in order. */
val TargetSpec.locators: List<Locator> get() = listOf(primary) + alternatives

/** A target trying [locators] in order; null when none is left. */
fun targetOf(locators: List<Locator>, occurrence: Int? = null): TargetSpec? =
    locators.firstOrNull()?.let { TargetSpec(it, locators.drop(1), occurrence) }

/**
 * The same conditions, with each one about [old] now about [new]. A recorded step is preceded by
 * a wait for its own target; when the step is pointed elsewhere the wait has to follow, or it
 * keeps waiting for the element the step no longer uses.
 */
fun ActionPolicy.retarget(old: TargetSpec, new: TargetSpec): ActionPolicy {
    fun List<UiPredicate>.swap() = map { predicate ->
        if (predicate !is UiPredicate.ForTarget || predicate.target != old) return@map predicate
        when (predicate) {
            is UiPredicate.TargetPresent -> predicate.copy(target = new)
            is UiPredicate.TargetAbsent -> predicate.copy(target = new)
            is UiPredicate.TargetEnabled -> predicate.copy(target = new)
            is UiPredicate.TextEquals -> predicate.copy(target = new)
            is UiPredicate.CheckedEquals -> predicate.copy(target = new)
        }
    }
    return copy(
        preconditions = preconditions.swap(),
        postconditions = postconditions.swap(),
        resumePreconditions = resumePreconditions.swap(),
    )
}
