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
package com.nexflow.core.automation.interpreter

import java.math.BigDecimal
import java.math.MathContext

/**
 * Variable substitution and boolean expressions, shared by the If action inside
 * [FlowInterpreter] and by the flow-level EXPRESSION condition (which runs before the
 * interpreter is even involved). One implementation so the two can never drift apart.
 */
object ExpressionEvaluator {

    /**
     * Replaces `{{varName}}` tokens with current variable values. Unknown names are left as-is, so
     * a typo stays visible in the result instead of turning into an empty string.
     *
     * One pass over the template rather than one `replace` per variable: replacing in sequence made
     * the result depend on the map's iteration order, and substituted `{{x}}` sequences that were
     * part of a *value* — reachable now that an HTTP response can be stored in a variable.
     */
    fun interpolate(template: String, variables: Map<String, String>): String =
        REFERENCE.replace(template) { match -> variables[match.groupValues[1].trim()] ?: match.value }

    /**
     * The variable names [template] refers to, as [interpolate] would look them up. Used to decide
     * whether a config value is steered by data that came from outside the flow.
     */
    fun references(template: String): Set<String> =
        REFERENCE.findAll(template).map { it.groupValues[1].trim() }.toSet()

    /** [template] with every `{{from}}`, however it is spaced, now reading `{{to}}`. */
    fun renameReference(template: String, from: String, to: String): String =
        REFERENCE.replace(template) { match -> if (match.groupValues[1].trim() == from) "{{$to}}" else match.value }

    /**
     * Interpolates [template] and reports whether every `{{name}}` in it resolved.
     *
     * "Did it resolve" has to be judged against the template, not the result: a value that itself
     * contains `{{…}}` — an API response, say — would otherwise look like an unresolved reference.
     */
    private fun resolve(template: String, variables: Map<String, String>): Resolved {
        var allResolved = true
        val text = REFERENCE.replace(template) { match ->
            variables[match.groupValues[1].trim()] ?: match.value.also { allResolved = false }
        }
        return Resolved(text, allResolved)
    }

    private class Resolved(val text: String, val allResolved: Boolean)

    /**
     * Evaluates [template] as arithmetic over decimal numbers with `+ - * /`, or returns null when
     * it is not arithmetic — ordinary text assigned by a SET_VARIABLE has to pass through untouched.
     *
     * **The structure comes from the template, never from a variable's value.** Each operand is a
     * number written in the template or a lone `{{name}}` whose value is a number; each operator is
     * written in the template. A value is never re-read as an expression. That matters because a
     * value can come from a stranger: `x = {{trigger.body}}` used to evaluate an SMS reading
     * "3 - 1" and store "2" — and one reading "1e999999999 * 1" made BigDecimal expand a
     * billion-digit number, which ran the app out of memory.
     *
     * **Every operator must have whitespace on both sides.** That is what separates `{{count}} + 1`
     * from a value that merely contains an operator character: without the rule, storing the date
     * `2026-08-10` would quietly become `2008`, and a phone number or a version string would be
     * mangled the same way. Precedence is the usual one, `*` and `/` before `+` and `-`.
     *
     * Numbers are plain decimals (`12`, `-0.5`, `.5`) of at most [MAX_NUMBER_LENGTH] characters;
     * exponent notation is not accepted, which is what keeps every result a modest size.
     *
     * [java.math.BigDecimal] rather than Double so a counter stays exact: `0.1 + 0.2` is `0.3`, and
     * `1 + 1` is `2` rather than `2.0`.
     *
     * @throws ArithmeticException on division by zero.
     */
    fun arithmeticOrNull(template: String, variables: Map<String, String> = emptyMap()): String? {
        // References are masked before splitting, so `{{ count }} + 1` — a name with spaces inside
        // the braces — is still one operand. A masked reference holds no whitespace of its own.
        val names = mutableListOf<String>()
        val masked = REFERENCE.replace(template) { match ->
            names += match.groupValues[1].trim()
            "$MASK${names.size - 1}$MASK"
        }
        // Mandatory whitespace makes the token split exact — no tokenizer to disagree with.
        val tokens = masked.trim().split(WHITESPACE)
        if (tokens.size < 3 || tokens.size % 2 == 0) return null

        val values = mutableListOf<BigDecimal>()
        val operators = mutableListOf<String>()
        tokens.forEachIndexed { index, token ->
            if (index % 2 == 0) {
                val text = MASKED_REFERENCE.matchEntire(token)
                    ?.let { variables[names[it.groupValues[1].toInt()]]?.trim() ?: return null }
                    ?: token
                values += parseNumber(text) ?: return null
            } else {
                if (token !in HIGH_PRECEDENCE && token !in LOW_PRECEDENCE) return null
                operators += token
            }
        }

        // Two left-to-right passes: `*` and `/` collapse first, then what remains is a flat chain.
        for (pass in listOf(HIGH_PRECEDENCE, LOW_PRECEDENCE)) {
            var i = 0
            while (i < operators.size) {
                if (operators[i] !in pass) {
                    i++
                    continue
                }
                values[i] = apply(values[i], operators[i], values[i + 1])
                values.removeAt(i + 1)
                operators.removeAt(i)
            }
        }
        return values.single().stripTrailingZeros().toPlainString()
    }

    private fun parseNumber(text: String): BigDecimal? =
        if (text.length <= MAX_NUMBER_LENGTH && PLAIN_DECIMAL.matches(text)) text.toBigDecimalOrNull() else null

    /** Longest operand accepted; far beyond any counter, small enough that results stay small. */
    const val MAX_NUMBER_LENGTH = 40

    private fun apply(left: BigDecimal, op: String, right: BigDecimal): BigDecimal = when (op) {
        "+" -> left + right
        "-" -> left - right
        "*" -> left * right
        // A non-terminating quotient (1 / 3) throws without a rounding context.
        else -> left.divide(right, MathContext.DECIMAL64)
    }

    /**
     * Evaluates a boolean expression after variable interpolation.
     *
     * Supported forms (see docs/FLOW_SCHEMA.md):
     * - "true" / "false" literals (case-insensitive)
     * - binary comparisons: ==, !=, <=, >=, <, > — numeric when both sides parse
     *   as numbers, otherwise case-insensitive string comparison
     */
    fun evaluate(expression: String, variables: Map<String, String>): Boolean {
        val template = expression.trim()
        // Split on an operator the *user* wrote, before interpolation. Splitting the resolved string
        // let a value decide where the expression divides: an API field or a URL holding "==" would
        // be cut in half and compared against the wrong thing.
        val split = findOperator(template)
            // Nothing to split on: the whole thing is a truthy check. Resolve it first so a variable
            // holding "true" — or holding an entire expression — still behaves as it used to.
            ?: return interpolate(template, variables).let { resolved ->
                findOperator(resolved)
                    ?.let { compare(resolved, it, variables, alreadyResolved = true) }
                    ?: resolved.equals("true", ignoreCase = true)
            }
        return compare(template, split, variables, alreadyResolved = false)
    }

    private fun compare(
        text: String,
        split: Split,
        variables: Map<String, String>,
        alreadyResolved: Boolean,
    ): Boolean {
        val rawLeft = text.substring(0, split.index)
        val rawRight = text.substring(split.index + split.op.length)
        val left: String
        val right: String
        if (alreadyResolved) {
            left = rawLeft.trim().removeSurrounding("\"")
            right = rawRight.trim().removeSurrounding("\"")
        } else {
            val l = resolve(rawLeft, variables)
            val r = resolve(rawRight, variables)
            // A name that resolved to nothing is a typo, a trigger that reported no such value, or
            // an import against variables this device does not have. Comparing the literal text
            // "{{battery}}" against "20" answered *some* ordering question — "{{x}} > 5" came back
            // true because '{' outranks '5' — and the flow then took a branch on a value it never
            // had. An unanswerable condition must not fire.
            if (!l.allResolved || !r.allResolved) return false
            left = l.text.trim().removeSurrounding("\"")
            right = r.text.trim().removeSurrounding("\"")
        }

        // Operands can be outside text (an SMS body, an HTTP response): plain, bounded decimals only.
        val leftNumber = parseNumber(left)
        val rightNumber = parseNumber(right)
        val comparison = if (leftNumber != null && rightNumber != null) {
            leftNumber.compareTo(rightNumber)
        } else {
            left.compareTo(right, ignoreCase = true)
        }
        return when (split.op) {
            "==" -> comparison == 0
            "!=" -> comparison != 0
            "<=" -> comparison <= 0
            ">=" -> comparison >= 0
            "<" -> comparison < 0
            else -> comparison > 0
        }
    }

    /**
     * The left-most operator, preferring the two-character form where both could match — otherwise
     * `<=` would be read as `<` with a right operand of `= 20`.
     */
    private fun findOperator(text: String): Split? = OPERATORS
        .mapNotNull { op -> text.indexOf(op).takeIf { it > 0 }?.let { Split(op, it) } }
        .minWithOrNull(compareBy({ it.index }, { -it.op.length }))

    private class Split(val op: String, val index: Int)

    private val OPERATORS = listOf("==", "!=", "<=", ">=", "<", ">")

    private val WHITESPACE = Regex("""\s+""")
    private val PLAIN_DECIMAL = Regex("""[+-]?(\d+\.?\d*|\.\d+)""")

    /** Stands in for a `{{reference}}` while a template is split; cannot occur in typed text. */
    private const val MASK = '\u0000'
    private val MASKED_REFERENCE = Regex("""\u0000(\d+)\u0000""")
    private val HIGH_PRECEDENCE = setOf("*", "/")
    private val LOW_PRECEDENCE = setOf("+", "-")

    /** @see FlowInterpreter.GLOBAL_PREFIX — `g:`-namespaced names are ordinary references here. */
    private val REFERENCE = Regex("""\{\{([^{}]+)\}\}""")
}
